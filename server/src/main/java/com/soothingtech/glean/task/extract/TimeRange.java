package com.soothingtech.glean.task.extract;

import java.time.OffsetDateTime;

/**
 * 一条消息里解析出的时间信息（#31）。
 *
 * <p>三列语义沿用 {@code task} 表：{@code windowStart/windowEnd} 是"sometime between"的窗口，
 * {@code deadline} 是"before/截止"的死线。三列全 null 且精度为 UNKNOWN 表示"说不清"。
 *
 * @param windowStart  窗口起点，可空
 * @param windowEnd    窗口终点，可空
 * @param deadline     截止时刻，可空
 * @param precision    解析精度
 * @param evidence     时间短语在原文中的码位区间，可空
 * @param rawPhrase    命中的原始短语，用于排查
 */
public record TimeRange(
        OffsetDateTime windowStart,
        OffsetDateTime windowEnd,
        OffsetDateTime deadline,
        TimePrecision precision,
        EvidenceSpan evidence,
        String rawPhrase
) {

    /** 说不清：三列为 null，精度 UNKNOWN */
    public static TimeRange unknown(String rawPhrase) {
        return new TimeRange(null, null, null, TimePrecision.UNKNOWN, null, rawPhrase);
    }

    public static TimeRange unknown(String rawPhrase, EvidenceSpan evidence) {
        return new TimeRange(null, null, null, TimePrecision.UNKNOWN, evidence, rawPhrase);
    }

    public boolean isEmpty() {
        return windowStart == null && windowEnd == null && deadline == null;
    }

    /** 分项置信度 {@code c_time}：确定值高，区间中，说不清 0 */
    public double cTime() {
        return switch (precision) {
            case MINUTE -> 1.0;
            case HOUR -> 0.9;
            case DAY -> 0.8;
            case RANGE -> 0.5;
            case UNKNOWN -> 0.0;
        };
    }
}
