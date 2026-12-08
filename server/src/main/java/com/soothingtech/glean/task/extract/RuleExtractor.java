package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.ingest.pipeline.RulePrefilter;
import com.soothingtech.glean.task.domain.TaskType;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 规则抽取（#30）：判类型 + 生成标题 + 记录字段级证据区间。
 *
 * <p>类型判定<b>只读复用</b> ingest 的 {@link RulePrefilter}（已加载 {@code lexicon_entry} 的 Aho-Corasick Trie），
 * 不修改 ingest 任何代码，也不直接查 {@code lexicon_entry} 表。
 *
 * <p>本片不做时间/地点解析（#31/#32），二者由接入层保持为空。
 *
 * <p>关键约定：
 * <ul>
 *   <li>证据区间以 <b>Unicode 码位</b>计，左闭右开，必须落在原文内；越界抛 {@link EvidenceOutOfRangeException}（→ E2002）</li>
 *   <li>未命中词典时返回 {@link Draft#degraded(String, Map)}，<b>不抛异常</b>，交由接入层降级落库</li>
 *   <li>标题只允许是原文的<b>连续片段</b>；一旦被截断即降低 {@code c_title}</li>
 * </ul>
 */
@Component
public class RuleExtractor {

    /** 标题上限，与 {@code task.title varchar(60)} 一致 */
    static final int TITLE_MAX = 60;

    /** 类型由词典唯一命中时的置信度 */
    static final double C_TYPE_EXACT = 1.0;
    /** 类型只能靠同义词等非首选词命中时的置信度 */
    static final double C_TYPE_SUGGESTED = 0.6;
    /** 标题为原文完整连续片段 */
    static final double C_TITLE_EXACT = 1.0;
    /** 标题被截断到 TITLE_MAX */
    static final double C_TITLE_TRUNCATED = 0.5;

    private final RulePrefilter rulePrefilter;

    public RuleExtractor(RulePrefilter rulePrefilter) {
        this.rulePrefilter = rulePrefilter;
    }

    /** 原文的全部码位数（emoji 等代理对按 1 计） */
    public static int codePointLength(String text) {
        return text == null ? 0 : text.codePointCount(0, text.length());
    }

    /**
     * 抽取一条文本。任何"识别不出"的情况都走降级而不是抛异常；
     * 只有证据区间越界（即代码自身算错）才抛 {@link EvidenceOutOfRangeException}。
     */
    public Draft extract(String text) {
        Map<String, EvidenceSpan> evidence = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return Draft.degraded("EMPTY_TEXT", evidence);
        }

        RulePrefilter.PrefilterResult result;
        try {
            result = rulePrefilter.evaluate(text);
        } catch (RuntimeException e) {
            // 词典不可用不应导致任务丢失
            return Draft.degraded("PREFILTER_UNAVAILABLE", evidence);
        }

        TaskType type = resolveType(text, result.suggestedType(), evidence);
        if (type == null) {
            // 未命中词典：不猜类型、不编标题
            return Draft.degraded("LEXICON_MISS", evidence);
        }

        double cType = result.score() >= 0.85 ? C_TYPE_EXACT : C_TYPE_SUGGESTED;

        Map<String, Double> parts = new LinkedHashMap<>();
        parts.put("c_type", cType);

        String title = buildTitle(text, evidence);
        if (title == null) {
            parts.put("c_title", 0.0);
            return new Draft(type, null, evidence, parts, "TITLE_UNAVAILABLE");
        }
        parts.put("c_title", evidence.containsKey("title")
                && evidence.get("title").length() < codePointLength(text)
                ? C_TITLE_TRUNCATED : C_TITLE_EXACT);

        return new Draft(type, title, evidence, parts, null);
    }

    /**
     * 由 {@code suggestedType}（中文 db 值）解析枚举，并在原文中定位对应证据区间。
     * 找不到中文键时尝试按英文 code 解析（便于测试与上游口径变化）。
     */
    private TaskType resolveType(String text, String suggestedType, Map<String, EvidenceSpan> evidence) {
        if (suggestedType == null || suggestedType.isBlank()) {
            return null;
        }
        TaskType type = TaskType.fromDbValue(suggestedType);
        if (type == null) {
            type = TaskType.fromCode(suggestedType);
        }
        if (type == null) {
            return null;
        }
        EvidenceSpan span = locateTypeKeyword(text, type);
        if (span != null) {
            evidence.put("type", span);
        }
        return type;
    }

    /** 在原文中找该类型的代表性关键词，作为类型的证据区间 */
    private EvidenceSpan locateTypeKeyword(String text, TaskType type) {
        String keyword = LexiconKeywords.firstMatch(text, type);
        if (keyword == null) {
            return null;
        }
        int start = text.indexOf(keyword);
        if (start < 0) {
            return null;
        }
        int cpStart = text.codePointCount(0, start);
        int cpEnd = cpStart + codePointLength(keyword);
        return EvidenceSpan.of(text, cpStart, cpEnd);
    }

    /**
     * 标题：取原文第一个句读/换行之前的连续片段，去首尾空白；超过 60 码位则截断。
     * 返回 {@code null} 表示原文只含空白，无可截取内容。
     */
    private String buildTitle(String text, Map<String, EvidenceSpan> evidence) {
        String stripped = text.strip();
        if (stripped.isEmpty()) {
            return null;
        }
        // 在码位维度上定位第一段
        int[] points = stripped.codePoints().toArray();
        int endIndex = points.length;
        for (int i = 0; i < points.length; i++) {
            if (points[i] == '\n' || points[i] == '\r' || "。！？；…!?;".indexOf(points[i]) >= 0) {
                endIndex = i;
                break;
            }
        }
        if (endIndex == 0) {
            // 首字符就是标点，退化到整段
            endIndex = points.length;
        }

        int leadTrim = 0;
        while (leadTrim < endIndex && Character.isWhitespace(points[leadTrim])) {
            leadTrim++;
        }
        int tailTrim = endIndex;
        while (tailTrim > leadTrim && Character.isWhitespace(points[tailTrim - 1])) {
            tailTrim--;
        }
        if (tailTrim <= leadTrim) {
            return null;
        }

        // 在原始（未 strip）文本里定位该片段的码位区间，保证 evidence 指向原文
        int cpOffsetOfStripped = codePointLength(text.substring(0, text.indexOf(stripped)));
        int cpStart = cpOffsetOfStripped + leadTrim;
        int cpEnd = cpOffsetOfStripped + tailTrim;

        boolean truncated = cpEnd - cpStart > TITLE_MAX;
        int effectiveEnd = truncated ? cpStart + TITLE_MAX : cpEnd;

        EvidenceSpan span = EvidenceSpan.of(text, cpStart, effectiveEnd);
        evidence.put("title", span);
        return span.text();
    }
}
