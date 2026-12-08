package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.ingest.domain.LexiconEntryRepository;
import com.soothingtech.glean.ingest.pipeline.RulePrefilter;
import com.soothingtech.glean.task.domain.TaskType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * #30 规则抽取单测：表驱动覆盖五种类型，外加降级、证据区间越界与码位计算。
 *
 * <p>用真实词典（{@code lexicon_entry} 由 Flyway V3 预置），所以连的是集成测试库
 * {@code glean_task_test}；不需要启动 Web 层。
 */
@SpringBootTest
@ActiveProfiles("test")
class RuleExtractorTest {

    @Autowired
    private RuleExtractor ruleExtractor;

    @Autowired
    private RulePrefilter rulePrefilter;

    @Autowired
    private LexiconEntryRepository lexiconRepository;

    @BeforeEach
    void rebuildLexicon() {
        // 保证 Trie 已按当前库中的词典装载（RulePrefilter 只在启动时 reload 一次）
        rulePrefilter.reload();
    }

    @Test
    void lexiconIsLoaded() {
        assertThat(lexiconRepository.count()).isGreaterThan(0);
    }

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @CsvSource({
            "周六下午去菜鸟驿站取快递，取件码 8-2-1234, PICKUP",
            "这周五前把电费 50 元交了, PAYMENT",
            "明天上午去校医院预约体检, BOOKING",
            "月底之前把借的书还到图书馆, RETURN",
            "明天班会记得带上材料, APPOINTMENT"
    })
    void classifiesFiveTaskTypes(String text, String expectedCode) {
        Draft draft = ruleExtractor.extract(text);

        assertThat(draft.hasType()).as("应判出类型: %s", text).isTrue();
        assertThat(draft.type()).isEqualTo(TaskType.fromCode(expectedCode));
        assertThat(draft.degradedReason()).isNull();
        assertThat(draft.hasTitle()).as("应生成标题: %s", text).isTrue();

        // 每个字段都带证据区间，且落在原文内
        assertThat(draft.evidence()).containsKey("type").containsKey("title");
        assertSpansWithinText(draft, text);
    }

    @Test
    void titleIsContinuousSnippetOfOriginalText() {
        String text = "周六下午去菜鸟驿站取快递，取件码 8-2-1234";
        Draft draft = ruleExtractor.extract(text);

        String title = draft.title();
        assertThat(text).contains(title);
        EvidenceSpan span = draft.evidence().get("title");
        assertThat(span.text()).isEqualTo(title);
        assertThat(EvidenceSpan.substringByCodePoint(text, span.start(), span.end())).isEqualTo(title);
    }

    @Test
    void typeEvidencePointsAtTheMatchedKeyword() {
        String text = "这周五前把电费 50 元交了";
        Draft draft = ruleExtractor.extract(text);

        EvidenceSpan span = draft.evidence().get("type");
        assertThat(span).isNotNull();
        assertThat(span.text()).isIn("交费", "缴费", "电费", "交", "缴");
    }

    @Test
    void lexiconMissDegradesWithoutThrowing() {
        Draft draft = ruleExtractor.extract("哈哈哈哈今天天气真好啊");

        assertThat(draft.hasType()).as("未命中不应猜类型").isFalse();
        assertThat(draft.hasTitle()).as("未命中不应编标题").isFalse();
        assertThat(draft.degraded()).isTrue();
        assertThat(draft.degradedReason()).isEqualTo("LEXICON_MISS");
        assertThat(draft.confidenceParts()).containsEntry("c_type", 0.0);
    }

    @Test
    void emptyTextDegrades() {
        assertThat(ruleExtractor.extract("   ").degradedReason()).isEqualTo("EMPTY_TEXT");
        assertThat(ruleExtractor.extract(null).degradedReason()).isEqualTo("EMPTY_TEXT");
    }

    @Test
    void longTitleIsTruncatedTo60CodePointsAndDownWeighted() {
        String filler = "这是一段很长的待办描述".repeat(10);
        String text = "取快递 " + filler;
        Draft draft = ruleExtractor.extract(text);

        assertThat(draft.hasTitle()).isTrue();
        assertThat(RuleExtractor.codePointLength(draft.title())).isEqualTo(60);
        assertThat(draft.confidenceParts().get("c_title")).isLessThan(1.0);
        EvidenceSpan span = draft.evidence().get("title");
        assertThat(span.length()).isEqualTo(60);
        assertSpansWithinText(draft, text);
    }

    @Test
    void codePointsAreUsedNotCharCounts() {
        // 前面放 3 个 emoji（每个 2 个 char、1 个码位），验证区间按码位而非 char 计算
        String emoji = "\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00";
        String text = emoji + "记得去菜鸟驿站取快递";
        Draft draft = ruleExtractor.extract(text);

        assertThat(text.length()).isGreaterThan(RuleExtractor.codePointLength(text));
        assertSpansWithinText(draft, text);
        EvidenceSpan span = draft.evidence().get("title");
        assertThat(span.start()).isZero();
        assertThat(EvidenceSpan.substringByCodePoint(text, span.start(), span.end())).isEqualTo(draft.title());
    }

    @Test
    void evidenceSpanRejectsOutOfRange() {
        String text = "取快递";
        assertThatThrownBy(() -> EvidenceSpan.of(text, 0, 99))
                .isInstanceOf(EvidenceOutOfRangeException.class);
        assertThatThrownBy(() -> EvidenceSpan.of(text, -1, 1))
                .isInstanceOf(EvidenceOutOfRangeException.class);
        assertThatThrownBy(() -> EvidenceSpan.of(text, 2, 2))
                .as("空区间视为不合法")
                .isInstanceOf(EvidenceOutOfRangeException.class);
    }

    /** 任务卡"手工验"那句原文，必须判为取件并带证据 */
    @Test
    void manualAcceptancePhraseFromTaskCard() {
        String text = "周六下午去菜鸟驿站取快递";
        Draft draft = ruleExtractor.extract(text);
        assertThat(draft.type()).isEqualTo(TaskType.PICKUP);
        assertThat(draft.evidence()).containsKeys("type", "title");
        assertThat(draft.evidence().get("type").text()).isNotEmpty();
        assertSpansWithinText(draft, text);
    }

    private static void assertSpansWithinText(Draft draft, String text) {
        int total = RuleExtractor.codePointLength(text);
        for (Map.Entry<String, EvidenceSpan> entry : draft.evidence().entrySet()) {
            EvidenceSpan span = entry.getValue();
            assertThat(span.start()).as("%s.start", entry.getKey()).isGreaterThanOrEqualTo(0);
            assertThat(span.end()).as("%s.end", entry.getKey()).isLessThanOrEqualTo(total);
            assertThat(span.start()).as("%s 区间非空", entry.getKey()).isLessThan(span.end());
            assertThat(span.text()).as("%s.text 与区间一致", entry.getKey())
                    .isEqualTo(EvidenceSpan.substringByCodePoint(text, span.start(), span.end()));
        }
    }
}
