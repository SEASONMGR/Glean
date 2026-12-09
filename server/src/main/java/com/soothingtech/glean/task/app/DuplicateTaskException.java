package com.soothingtech.glean.task.app;

/**
 * 建任务时撞上 {@code uq_task_fragment} 唯一索引（并发重复投递，返修 N2）。
 *
 * <p>抛出它是为了让所在事务正常回滚——绝不能在事务内吞掉
 * {@link org.springframework.dao.DataIntegrityViolationException} 后继续提交，
 * 那样事务已被标记 rollback-only，提交时仍会炸。
 * 上层（{@code MessageIngestedConsumer}）捕获本异常并当作"重复，忽略"处理。
 */
public class DuplicateTaskException extends RuntimeException {

    private final String messageId;

    public DuplicateTaskException(String messageId, Throwable cause) {
        super("任务已存在，唯一索引拦截 messageId=" + messageId, cause);
        this.messageId = messageId;
    }

    public String getMessageId() {
        return messageId;
    }
}
