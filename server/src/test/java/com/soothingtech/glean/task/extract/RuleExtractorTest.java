package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.ingest.pipeline.RulePrefilter;
import com.soothingtech.glean.task.domain.TaskType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #30 规则抽取纯单测（评审非阻塞 1：不再挂 {@code @SpringBootTest}）。
 *
 * <p>不启动 Spring、不连数据库：{@link RulePrefilter} 用桩替身，直接返回指定的
 * {@code suggestedType} / {@code score}，从而能精确构造 B1（无证据区间）、
 * B2（首句不算截断）、B5（初筛抛异常）等分支。
 */
class RuleExtractorTest {

    /** 造一个返回固定结果的 RulePrefilter 桩 */
    private static RulePrefilter stub(String suggestedType, double score) {
        RulePrefilter prefilter = mock(RulePrefilter.class);
        when(prefilter.evaluate(anyString()))
                .thenReturn(new RulePrefilter.PrefilterResult(true, List.of("stub"), suggestedType, score));
        return prefilter;
    }

    private static RuleExtractor extractor(String suggestedType, double score) {
        return new RuleExtractor(stub(suggestedType, score));
    }

    // ================= 基础：类型 + 标题 + 证据 =================

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @CsvSource({
            "周六下午去菜鸟驿站取快递，取件码 8-2-1234, 取件",
            "这周五前把电费 50 元交了, 缴费",
            "明天上午去校医院预约体检, 预约",
            "月底之前把借的书还到图书馆, 归还",
            "明天班会记得带上材料, 约定"
    })
    void classifiesFiveTaskTypes(String text, String suggestedDbValue) {
        Draft draft = extractor(suggestedDbValue, 1.0).extract(text);

        assertThat(draft.hasType()).as("应判出类型: %s", text).isTrue();
        assertThat(draft.type()).isEqualTo(TaskType.fromDbValue(suggestedDbValue));
        assertThat(draft.typeEvidenceMissing()).isFalse();
        assertThat(draft.hasTitle()).isTrue();
        assertThat(draft.evidence()).containsKeys("type", "title");
        assertSpansWithinText(draft, text);
    }

    @Test
    void titleIsContinuousSnippetOfOriginalText() {
        String text = "周六下午去菜鸟驿站取快递，取件码 8-2-1234";
        Draft draft = extractor("取件", 1.0).extract(text);

        assertThat(text).contains(draft.title());
        EvidenceSpan span = draft.evidence().get("title");
        assertThat(span.text()).isEqualTo(draft.title());
    }

    // ================= B1：类型无证据时不得满分 =================

    @Test
    void b1TypeWithoutEvidenceIsDownWeighted() {
        // 初筛给出"取件"，但原文里没有任何取件类关键词 → 定位不到证据区间
        String text = "今天下午三点去办点事";
        Draft draft = extractor("取件", 1.0).extract(text);

        assertThat(draft.hasType()).isTrue();
        assertThat(draft.typeEvidenceMissing()).as("应标记类型证据缺失").isTrue();
        assertThat(draft.evidence()).doesNotContainKey("type");
        assertThat(draft.confidenceParts().get("c_type"))
                .as("没有证据区间时 c_type 必须压到 0.6 以下")
                .isLessThan(0.6);
    }

    @Test
    void b1TypeWithEvidenceKeepsFullScore() {
        Draft draft = extractor("取件", 1.0).extract("周六下午去菜鸟驿站取快递");

        assertThat(draft.typeEvidenceMissing()).isFalse();
        assertThat(draft.evidence()).containsKey("type");
        assertThat(draft.confidenceParts().get("c_type")).isEqualTo(RuleExtractor.C_TYPE_EXACT);
    }

    // ================= B2：首句不是截断 =================

    @Test
    void b2FirstSentenceIsNotTreatedAsTruncation() {
        String text = "取快递。记得带身份证";
        Draft draft = extractor("取件", 1.0).extract(text);

        assertThat(draft.title()).isEqualTo("取快递");
        assertThat(draft.confidenceParts().get("c_title"))
                .as("只取首句不等于截断，c_title 不应降权")
                .isEqualTo(RuleExtractor.C_TITLE_EXACT);
    }

    @Test
    void b2ActuallyTruncatedTitleIsDownWeighted() {
        String text = "取快递 " + "这是一段很长的待办描述".repeat(10);
        Draft draft = extractor("取件", 1.0).extract(text);

        assertThat(RuleExtractor.codePointLength(draft.title())).isEqualTo(RuleExtractor.TITLE_MAX);
        assertThat(draft.confidenceParts().get("c_title"))
                .as("真的被截断时才降权")
                .isEqualTo(RuleExtractor.C_TITLE_TRUNCATED);
    }

    // ================= B5：不静默吞异常 =================

    @Test
    void b5PrefilterFailureIsRecordedNotSwallowed() {
        RulePrefilter boom = mock(RulePrefilter.class);
        when(boom.evaluate(anyString())).thenThrow(new IllegalStateException("trie broken"));

        Draft draft = new RuleExtractor(boom).extract("随便什么文本");

        assertThat(draft.degradedReason()).isEqualTo("PREFILTER_UNAVAILABLE");
        // 异常本身由 log.warn(..., e) 记录（日志侧由代码评审保证），这里断言降级结果正确
        assertThat(draft.hasType()).isFalse();
    }

    // ================= 降级与码位 =================

    @Test
    void lexiconMissDegradesWithoutThrowing() {
        Draft draft = extractor(null, 0.0).extract("哈哈哈哈哈");

        assertThat(draft.hasType()).isFalse();
        assertThat(draft.degradedReason()).isEqualTo("LEXICON_MISS");
        assertThat(draft.confidenceParts()).containsEntry("c_type", 0.0);
    }

    @Test
    void emptyTextDegrades() {
        assertThat(extractor("取件", 1.0).extract("   ").degradedReason()).isEqualTo("EMPTY_TEXT");
        assertThat(extractor("取件", 1.0).extract(null).degradedReason()).isEqualTo("EMPTY_TEXT");
    }

    @Test
    void codePointsAreUsedNotCharCounts() {
        // 评审非阻塞 2：不再自证循环 —— 断言 concrete 文本
        String emoji = "\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00";
        String text = emoji + "记得去菜鸟驿站取快递";
        Draft draft = extractor("取件", 1.0).extract(text);

        assertThat(draft.evidence().get("title").text())
                .isEqualTo(emoji + "记得去菜鸟驿站取快递");
        assertThat(draft.evidence().get("title").start()).isZero();
        // 3 个 emoji（各 1 码位）+ "记得去菜鸟驿站取快递"（10 码位）= 13
        assertThat(RuleExtractor.codePointLength(draft.evidence().get("title").text()))
                .isEqualTo(13);
    }

    @Test
    void evidenceSpanRejectsOutOfRangeAndEmpty() {
        String text = "取快递";
        assertThatThrownBy(() -> EvidenceSpan.of(text, 0, 99))
                .isInstanceOf(EvidenceOutOfRangeException.class)
                .satisfies(e -> assertThat(((EvidenceOutOfRangeException) e).getCode()).isEqualTo("E2002"));
        assertThatThrownBy(() -> EvidenceSpan.of(text, -1, 1))
                .isInstanceOf(EvidenceOutOfRangeException.class);
        assertThatThrownBy(() -> EvidenceSpan.of(text, 2, 2))
                .as("空区间也必须拒绝（统一规则）")
                .isInstanceOf(EvidenceOutOfRangeException.class);
    }

    // ================= 词表覆盖（非阻塞 3） =================

    @Test
    void lexiconKeywordsCoverThePresetDictionary() {
        // 这些词此前在 LexiconKeywords 里缺失，导致评审的探针输入找不到证据区间
        assertThat(LexiconKeywords.keywordsOf(TaskType.PICKUP)).contains("丰巢", "韵达");
        assertThat(LexiconKeywords.keywordsOf(TaskType.PAYMENT)).contains("饭卡");
        assertThat(LexiconKeywords.keywordsOf(TaskType.BOOKING)).contains("校医院");
        assertThat(LexiconKeywords.keywordsOf(TaskType.APPOINTMENT)).contains("DDL");
        // 每个类型都要有词，空表会让该类型永远拿不到证据区间
        for (TaskType type : TaskType.values()) {
            assertThat(LexiconKeywords.keywordsOf(type)).as("类型 %s 的关键词表", type).isNotEmpty();
        }
    }

    // ================= 阈值可配置（非阻塞 4） =================

    @Test
    void exactScoreThresholdIsConfigurable() {
        // 默认 0.85：0.9 分算"唯一命中"，0.8 分只算"建议"
        assertThat(extractor("取件", 0.9).extract("去菜鸟驿站取快递").confidenceParts().get("c_type"))
                .isEqualTo(RuleExtractor.C_TYPE_EXACT);
        assertThat(extractor("取件", 0.8).extract("去菜鸟驿站取快递").confidenceParts().get("c_type"))
                .isEqualTo(RuleExtractor.C_TYPE_SUGGESTED);

        // 把阈值调低到 0.7：同样的 0.8 分现在算"唯一命中"——行为随配置变，代码不变
        RuleExtractor tuned = new RuleExtractor(stub("取件", 0.8), 0.7);
        assertThat(tuned.extract("去菜鸟驿站取快递").confidenceParts().get("c_type"))
                .isEqualTo(RuleExtractor.C_TYPE_EXACT);
    }

    private static void assertSpansWithinText(Draft draft, String text) {
        int total = RuleExtractor.codePointLength(text);
        for (Map.Entry<String, EvidenceSpan> entry : draft.evidence().entrySet()) {
            EvidenceSpan span = entry.getValue();
            assertThat(span.start()).as("%s.start", entry.getKey()).isGreaterThanOrEqualTo(0);
            assertThat(span.end()).as("%s.end", entry.getKey()).isLessThanOrEqualTo(total);
            assertThat(span.start()).as("%s 区间非空", entry.getKey()).isLessThan(span.end());
        }
    }
}