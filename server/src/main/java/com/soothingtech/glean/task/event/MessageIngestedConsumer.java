package com.soothingtech.glean.task.event;

import com.soothingtech.glean.ingest.event.MessageIngestedOutboxPublisher;
import com.soothingtech.glean.task.app.TaskSkeletonService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 订阅 ingest 发布的 MessageIngested 领域事件（glean:events:message_ingested），
 * 为每条消息片段建一条任务骨架（#29，本片不做抽取）。
 *
 * <p>骨架照抄 {@code ConsentChangedConsumer}：createGroup + {@code @Scheduled(fixedDelay = 2000)}
 * + 手动 acknowledge + NOGROUP 重建。消费组与消费者名都带 task 后缀，避免与 ingest / 其他成员抢消息。
 *
 * <p>Outbox 会重投（最多 10 次）且不保证不重不漏，因此这里做两道幂等：
 * ① Redis 按 eventId 置键去重；② 数据库 {@code uq_task_fragment} 唯一索引兜底。
 */
@Component
public class MessageIngestedConsumer {

    public static final String GROUP_NAME = "glean-task-group";
    private static final String CONSUMER_NAME = MessageIngestedConsumer.class.getSimpleName();
    private static final String STREAM_KEY = MessageIngestedOutboxPublisher.STREAM_KEY;
    private static final String EVT_IDEM_PREFIX = "task:evt:message_ingested:";
    private static final String EVENT_TYPE = MessageIngestedOutboxPublisher.EVENT_TYPE;

    private static final Logger log = LoggerFactory.getLogger(MessageIngestedConsumer.class);

    private final StringRedisTemplate redis;
    private final TaskSkeletonService skeletonService;

    public MessageIngestedConsumer(StringRedisTemplate redis, TaskSkeletonService skeletonService) {
        this.redis = redis;
        this.skeletonService = skeletonService;
    }

    @PostConstruct
    public void ensureConsumerGroup() {
        try {
            redis.opsForStream().createGroup(STREAM_KEY, ReadOffset.from("0-0"), GROUP_NAME);
        } catch (RuntimeException e) {
            // 常见原因：消费组已存在（BUSYGROUP）或 stream 暂未创建；忽略并在消费时再兜底
            log.debug("初始化 task 消费组状态: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 2000)
    public void pollStream() {
        try {
            List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
                    Consumer.from(GROUP_NAME, CONSUMER_NAME),
                    StreamReadOptions.empty().count(20),
                    StreamOffset.create(STREAM_KEY, ReadOffset.lastConsumed()));
            if (records == null || records.isEmpty()) {
                return;
            }
            for (MapRecord<String, Object, Object> record : records) {
                try {
                    handleRecord(record.getValue());
                    redis.opsForStream().acknowledge(STREAM_KEY, GROUP_NAME, record.getId());
                } catch (RuntimeException ex) {
                    log.warn("处理 MessageIngested 事件失败 recordId={}", record.getId(), ex);
                }
            }
        } catch (RuntimeException e) {
            // 如果 stream 刚由 ingest 创建而消费组尚未建好，补建一次
            if (e.getMessage() != null && e.getMessage().contains("NOGROUP")) {
                ensureConsumerGroup();
            }
        }
    }

    /**
     * 处理一条流记录。载荷为 8 字段（MessageIngestedOutboxPublisher.java:54–61）。
     *
     * @return 是否新建了任务；幂等命中或载荷非法返回 false
     */
    boolean handleRecord(Map<Object, Object> raw) {
        String eventId = str(raw.get("eventId"));
        String eventType = str(raw.get("eventType"));
        String messageIdRaw = str(raw.get("messageId"));
        String userIdRaw = str(raw.get("userId"));

        if (eventType != null && !eventType.isBlank() && !EVENT_TYPE.equals(eventType)) {
            log.debug("忽略非 MessageIngested 事件 eventType={}", eventType);
            return false;
        }
        if (isBlank(messageIdRaw) || isBlank(userIdRaw)) {
            log.warn("MessageIngested 载荷缺少 messageId 或 userId，丢弃 eventId={}", eventId);
            return false;
        }

        UUID messageId;
        UUID userId;
        OffsetDateTime capturedAt;
        try {
            messageId = UUID.fromString(messageIdRaw.trim());
            userId = UUID.fromString(userIdRaw.trim());
            capturedAt = parseCapturedAt(str(raw.get("capturedAt")));
        } catch (RuntimeException e) {
            log.warn("MessageIngested 载荷字段不合法，丢弃 eventId={}", eventId, e);
            return false;
        }

        if (!markFresh(eventId)) {
            log.debug("MessageIngested 事件重复 eventId={}", eventId);
            return false;
        }

        boolean created;
        try {
            created = skeletonService.createSkeleton(userId, messageId, str(raw.get("sourceType")),
                    str(raw.get("text")), str(raw.get("fingerprint")), capturedAt);
        } catch (RuntimeException e) {
            // 处理失败：释放幂等键让 Outbox 补发时能重试
            release(eventId);
            throw e;
        }
        if (!created) {
            log.debug("消息片段已有任务，跳过 messageId={}", messageId);
        }
        return created;
    }

    /** 按 eventId 幂等，保留 24 小时；Redis 不可用时不阻断消费，交由唯一索引兜底 */
    private boolean markFresh(String eventId) {
        if (isBlank(eventId)) {
            return true;
        }
        try {
            Boolean fresh = redis.opsForValue().setIfAbsent(EVT_IDEM_PREFIX + eventId, "1", Duration.ofHours(24));
            return !Boolean.FALSE.equals(fresh);
        } catch (RuntimeException e) {
            log.debug("Redis 幂等不可用，依赖唯一索引兜底 eventId={}", eventId);
            return true;
        }
    }

    private void release(String eventId) {
        if (isBlank(eventId)) {
            return;
        }
        try {
            redis.delete(EVT_IDEM_PREFIX + eventId);
        } catch (RuntimeException ignored) {
            // 忽略
        }
    }

    private static OffsetDateTime parseCapturedAt(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        return OffsetDateTime.parse(raw.trim());
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
