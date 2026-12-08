package com.soothingtech.glean.task.extract;

/**
 * 时间表达式解析精度（V6 {@code task.time_precision}，CHECK 只认这 5 个值）。
 *
 * <p>{@code DAY/HOUR/MINUTE} 是"说得清"的确定值；{@code RANGE} 是能框出窗口但框不死；
 * {@code UNKNOWN} 是"说不清"，此时三列一律为 null，绝不瞎猜。
 */
public enum TimePrecision {

    /** 只知道哪一天（如「周三」「周五前」） */
    DAY,
    /** 精确到小时（如「明天下午三点前」里"下午"只约束到时段，取定时降为小时） */
    HOUR,
    /** 精确到分钟（如「15:30」「2026-12-05 09:00」） */
    MINUTE,
    /** 只能确定区间（如「本周内」「月底」） */
    RANGE,
    /** 说不清或没有时间信息 */
    UNKNOWN;

    public String code() {
        return name();
    }

    public static TimePrecision fromCode(String code) {
        if (code == null) {
            return UNKNOWN;
        }
        for (TimePrecision value : values()) {
            if (value.name().equalsIgnoreCase(code.trim())) {
                return value;
            }
        }
        return UNKNOWN;
    }

    public boolean isUnknown() {
        return this == UNKNOWN;
    }
}
