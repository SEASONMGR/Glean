package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.task.domain.TaskType;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次规则抽取的产物（#30）。
 *
 * <p>字段可以为空表示"降级"：未命中词典时不猜类型、不编标题，
 * 由接入层决定如何落库（见 {@code TaskSkeletonService}）。
 *
 * @param type            判出的类型；未命中时为 {@code null}
 * @param title           标题；未命中或无法截取时为 {@code null}
 * @param evidence        字段级证据区间，键为 {@code type} / {@code title}
 * @param confidenceParts 分项置信度，键为 {@code c_type} / {@code c_title}，供 #33 加权
 * @param degradedReason  降级原因（{@code LEXICON_MISS} 等）；未降级为 {@code null}
 */
public record Draft(
        TaskType type,
        String title,
        Map<String, EvidenceSpan> evidence,
        Map<String, Double> confidenceParts,
        String degradedReason
) {

    public Draft {
        evidence = evidence == null ? Map.of() : Map.copyOf(evidence);
        confidenceParts = confidenceParts == null ? Map.of() : Map.copyOf(confidenceParts);
    }

    /** 未命中词典的降级结果：type / title 留空，不抛异常 */
    public static Draft degraded(String reason, Map<String, EvidenceSpan> evidence) {
        Map<String, Double> parts = new LinkedHashMap<>();
        parts.put("c_type", 0.0);
        parts.put("c_title", 0.0);
        return new Draft(null, null, evidence, parts, reason);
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
