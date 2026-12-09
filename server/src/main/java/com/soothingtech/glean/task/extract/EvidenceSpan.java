package com.soothingtech.glean.task.extract;

import java.util.Objects;

/**
 * 字段级证据区间：{@code {span:[start, end], text}}。
 *
 * <p>位置以 <b>Unicode 码位</b>计（不是 {@code String.length()} 的 char 数），
 * 区间为左闭右开 {@code [start, end)}，必须落在原文范围内。
 * 出处：5.7.3.4 第 288–324 行"Draft JSON"与第 371 行"evidence.span 越界 → E2002"。
 *
 * <p>评审非阻塞 6：此前构造器允许空区间、{@link #of} 却拒绝，两套规则并存。
 * 现在统一为"区间必须非空且合法"，唯一入口是 {@link #of(String, int, int)}。
 */
public record EvidenceSpan(int start, int end, String text) {

    public EvidenceSpan {
        Objects.requireNonNull(text, "text");
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("证据区间不合法: [" + start + ", " + end + ")");
        }
    }

    /** 按码位在原文中截取区间文本；越界或空区间抛 {@link EvidenceOutOfRangeException} */
    public static EvidenceSpan of(String source, int start, int end) {
        if (source == null) {
            throw new EvidenceOutOfRangeException("原文为空，无法定位证据区间");
        }
        int total = RuleExtractor.codePointLength(source);
        if (start < 0 || end > total || start >= end) {
            // 越界即抽取结果不可信：由调用方转成 E2002
            throw new EvidenceOutOfRangeException(
                    "证据区间 [" + start + ", " + end + ") 越出原文（" + total + " 码位）");
        }
        return new EvidenceSpan(start, end, substringByCodePoint(source, start, end));
    }

    /** 按码位截取 [start, end) */
    static String substringByCodePoint(String source, int start, int end) {
        return source.substring(source.offsetByCodePoints(0, start), source.offsetByCodePoints(0, end));
    }

    public int length() {
        return end - start;
    }
}