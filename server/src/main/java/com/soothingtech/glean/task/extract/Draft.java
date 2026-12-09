package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.task.domain.TaskType;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次规则抽取的产物（#30，含 PR #56 评审返修）。
 *
 * <p>字段可以为空表示"降级"：未命中词典时不猜类型、不编标题，
 * 由接入层决定如何落库（见 {@code TaskSkeletonService}）。
 *
 * <p><b>B1</b>：{@code typeEvidenceMissing} 标记"判出了类型但找不到词典证据区间"——
 * 此时 {@code c_type} 必须被压低，不能出现"有结论、无证据、仍然满分"。
 *
 * <p>评审非阻塞 6：内部用 {@link LinkedHashMap} 保序，不再用 {@code Map.copyOf}（它会丢顺序）。
 *
 * @param type                判出的类型；未命中时为 {@code null}
 * @param title               标题；未命中或无法截取时为 {@code null}
 * @param evidence            字段级证据区间，键为 {@code type} / {@code title}
 * @param confidenceParts     分项置信度，键为 {@code c_type} / {@code c_title}，供 #33 加权
 * @param degradedReason      降级原因（{@code LEXICON_MISS} 等）；未降级为 {@code null}
 * @param typeEvidenceMissing 判出类型但词典里找不到可作证据的词
 */
public record Draft(
        TaskType type,
        String title,
        Map<String, EvidenceSpan> evidence,
        Map<String, Double> confidenceParts,
        String degradedReason,
        boolean typeEvidenceMissing
) {

    public Draft {
        evidence = evidence == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
        confidenceParts = confidenceParts == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(confidenceParts));
    }

    /** 未命中词典的降级结果：type / title 留空，不抛异常 */
    public static Draft degraded(String reason, Map<String, EvidenceSpan> evidence) {
        Map<String, Double> parts = new LinkedHashMap<>();
        parts.put("c_type", 0.0);
        parts.put("c_title", 0.0);
        return new Draft(null, null, evidence, parts, reason, false);
    }

    public boolean degraded() {
        return degradedReason != null;
    }

    public boolean hasType() {
        return type != null;
    }

    public boolean hasTitle() {
        return title != null && !title.isBlank();
    }
}