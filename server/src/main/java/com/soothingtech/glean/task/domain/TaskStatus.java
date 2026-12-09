package com.soothingtech.glean.task.domain;

import java.util.Map;
import java.util.Set;

/**
 * 任务状态（docs/contract/enums.json: TaskStatus，7 个值）。
 *
 * <p>{@link #canTransitionTo(TaskStatus)} 是状态迁移的唯一判断处，其余代码不得散落 if。
 * 非法迁移由 {@code TaskStateMachine} 转成 E2006（409）。
 */
public enum TaskStatus {

    CANDIDATE("候选"),
    PENDING_CONFIRM("待确认"),
    CONFIRMED("已确认"),
    SCHEDULED("已排程"),
    DONE("已完成"),
    CANCELLED("已取消"),
    EXPIRED("已过期");

    private final String label;

    TaskStatus(String label) {
        this.label = label;
    }

    public String code() {
        return name();
    }

    public String label() {
        return label;
    }

    /** 概要设计 5.3.3 状态机表；DONE / CANCELLED / EXPIRED 为终态 */
    private static final Map<TaskStatus, Set<TaskStatus>> ALLOWED = Map.of(
            CANDIDATE, Set.of(PENDING_CONFIRM, CONFIRMED, CANCELLED),
            PENDING_CONFIRM, Set.of(CONFIRMED, CANCELLED, EXPIRED),
            CONFIRMED, Set.of(SCHEDULED, DONE, CANCELLED),
            SCHEDULED, Set.of(DONE, CANCELLED, EXPIRED),
            DONE, Set.of(),
            CANCELLED, Set.of(),
            EXPIRED, Set.of());

    public Set<TaskStatus> allowedTargets() {
        return ALLOWED.getOrDefault(this, Set.of());
    }

    public boolean isTerminal() {
        return allowedTargets().isEmpty();
    }

    public boolean canTransitionTo(TaskStatus target) {
        return target != null && allowedTargets().contains(target);
    }

    public static TaskStatus fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (TaskStatus status : values()) {
            if (status.name().equalsIgnoreCase(code.trim())) {
                return status;
            }
        }
        return null;
    }
}
