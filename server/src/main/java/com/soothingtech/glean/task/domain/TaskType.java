package com.soothingtech.glean.task.domain;

/**
 * 任务类型（docs/contract/enums.json: TaskType）。
 *
 * <p>三列口径：{@link #code()} 用于接口与事件，{@link #dbValue()} 用于落库（中文），{@link #label()} 用于界面。
 * 数据库 {@code ck_task_type} 只认中文 db 值。
 */
public enum TaskType {

    PICKUP("取件", "取件"),
    PAYMENT("缴费", "缴费"),
    BOOKING("预约", "预约"),
    RETURN("归还", "归还"),
    APPOINTMENT("约定", "约定");

    private final String dbValue;
    private final String label;

    TaskType(String dbValue, String label) {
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

    /** 由落库值（中文）反查，未知值返回 null */
    public static TaskType fromDbValue(String dbValue) {
        if (dbValue == null) {
            return null;
        }
        for (TaskType type : values()) {
            if (type.dbValue.equals(dbValue)) {
                return type;
            }
        }
        return null;
    }

    /** 由接口 code（PICKUP）反查，未知值返回 null */
    public static TaskType fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (TaskType type : values()) {
            if (type.name().equalsIgnoreCase(code.trim())) {
                return type;
            }
        }
        return null;
    }
}
