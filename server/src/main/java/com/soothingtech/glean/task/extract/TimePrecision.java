package com.soothingtech.glean.task.extract;

/**
 * 时间表达式解析精度（V6 {@code task.time_precision}，CHECK 只认这 5 个值）。
 *
 * <p>三列口径与 {@code docs/contract/enums.json} 的其它枚举一致：
 * {@link #code()} 用于接口/事件，{@link #dbValue()} 用于落库，{@link #label()} 用于界面。
 *
 * <p>{@code DAY/HOUR/MINUTE} 是"说得清"的确定值；{@code RANGE} 能框出窗口但框不死；
 * {@code UNKNOWN} 是"说不清"，此时三列时间一律为 null，绝不瞎猜。
 * （评审非阻塞 9：本枚举已登记进 {@code docs/contract/enums.json}。）
 */
public enum TimePrecision {

    /** 只知道哪一天（如「周三」、「周五」） */
    DAY("DAY", "天"),
    /** 精确到小时（如「明天下午三点」里的"下午三点"） */
    HOUR("HOUR", "小时"),
    /** 精确到分钟（如「15:30」「下午三点半」） */
    MINUTE("MINUTE", "分钟"),
    /** 只能确定区间（如「本周内」「下周末」「月底」） */
    RANGE("RANGE", "区间"),
    /** 说不清或没有时间信息 */
    UNKNOWN("UNKNOWN", "待定");

    private final String dbValue;
    private final String label;

    TimePrecision(String dbValue, String label) {
        this.dbValue = dbValue;
        this.label = label;
    }

    public String code() {
        return name();
    }

    public String dbValue() {
        return dbValue;
    }

    public String label() {
        return label;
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

    public static TimePrecision fromDbValue(String dbValue) {
        if (dbValue == null) {
            return UNKNOWN;
        }
        for (TimePrecision value : values()) {
            if (value.dbValue.equalsIgnoreCase(dbValue.trim())) {
                return value;
            }
        }
        return UNKNOWN;
    }

    public boolean isUnknown() {
        return this == UNKNOWN;
    }
}
