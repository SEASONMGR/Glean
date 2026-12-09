package com.soothingtech.glean.task.domain;

import com.soothingtech.glean.common.BizException;
import com.soothingtech.glean.common.ErrorCodes;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 返修 N5：{@link Task#changeStatus(TaskStatus)} 必须走状态机守卫，非法迁移抛 E2006 且字段不变。
 * 纯单元测试，不依赖 Spring 与数据库。
 */
class TaskStatusTest {

    private static Task taskWith(TaskStatus status) {
        Task task = new Task(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "测试任务", TaskType.PICKUP, new BigDecimal("0.90"), status, Map.of());
        return task;
    }

    @Test
    void legalTransitionSucceeds() {
        Task task = taskWith(TaskStatus.CANDIDATE);

        assertThatCode(() -> task.changeStatus(TaskStatus.CONFIRMED)).doesNotThrowAnyException();

        assertThat(task.getStatus()).isEqualTo(TaskStatus.CONFIRMED);
    }

    @Test
    void fullHappyPathWalksTheStateMachine() {
        Task task = taskWith(TaskStatus.CANDIDATE);

        task.changeStatus(TaskStatus.CONFIRMED);
        task.changeStatus(TaskStatus.SCHEDULED);
        task.changeStatus(TaskStatus.DONE);

        assertThat(task.getStatus()).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void illegalTransitionThrowsE2006AndKeepsFields() {
        Task task = taskWith(TaskStatus.DONE);
        TaskStatus before = task.getStatus();
        String titleBefore = task.getTitle();
        int versionBefore = task.getVersion();

        assertThatThrownBy(() -> task.changeStatus(TaskStatus.CONFIRMED))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).getCode()).isEqualTo(ErrorCodes.TASK_ILLEGAL_TRANSITION);
                    assertThat(((BizException) e).getStatus()).isEqualTo(409);
                });

        assertThat(task.getStatus()).as("状态不应被改动").isEqualTo(before);
        assertThat(task.getTitle()).isEqualTo(titleBefore);
        assertThat(task.getVersion()).isEqualTo(versionBefore);
    }

    @Test
    void terminalStatesRejectAllTransitions() {
        for (TaskStatus terminal : new TaskStatus[]{TaskStatus.DONE, TaskStatus.CANCELLED, TaskStatus.EXPIRED}) {
            for (TaskStatus target : TaskStatus.values()) {
                if (target == terminal) {
                    continue;
                }
                Task task = taskWith(terminal);
                assertThatThrownBy(() -> task.changeStatus(target))
                        .as("%s -> %s 应被拒绝", terminal, target)
                        .isInstanceOf(BizException.class);
                assertThat(task.getStatus()).isEqualTo(terminal);
            }
        }
    }

    @Test
    void sameStatusIsIdempotent() {
        Task task = taskWith(TaskStatus.CONFIRMED);

        assertThatCode(() -> task.changeStatus(TaskStatus.CONFIRMED)).doesNotThrowAnyException();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.CONFIRMED);
    }

    @Test
    void nullTargetIsRejected() {
        Task task = taskWith(TaskStatus.CANDIDATE);

        assertThatThrownBy(() -> task.changeStatus(null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getCode())
                        .isEqualTo(ErrorCodes.TASK_ILLEGAL_TRANSITION));
        assertThat(task.getStatus()).isEqualTo(TaskStatus.CANDIDATE);
    }
}
