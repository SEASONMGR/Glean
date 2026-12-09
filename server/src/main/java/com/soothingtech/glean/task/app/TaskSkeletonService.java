package com.soothingtech.glean.task.app;

import com.soothingtech.glean.account.domain.ConsentLevel;
import com.soothingtech.glean.account.facade.ConsentFacade;
import com.soothingtech.glean.ingest.facade.MessageFragment;
import com.soothingtech.glean.ingest.facade.MessageQueryFacade;
import com.soothingtech.glean.task.domain.Task;
import com.soothingtech.glean.task.domain.TaskRepository;
import com.soothingtech.glean.task.domain.TaskRevision;
import com.soothingtech.glean.task.domain.TaskRevisionRepository;
import com.soothingtech.glean.task.domain.TaskStatus;
import com.soothingtech.glean.task.domain.TaskType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * #29 任务骨架：把一条消息片段搬成一条任务，**不做抽取**。
 *
 * <p>标题取原文首句截断、类型统一「约定」、时间与地点留空、置信度置固定值 0.50
 * （落在 0.60 以下 → 分流后属"静默"档，等 #30–#33 真正抽取后再改）。
 * 溯源只走 {@link MessageQueryFacade}，不直接查 message_fragment 表。
 */
@Service
public class TaskSkeletonService {

    /** 本片固定的置信度（#33 之前不参与真实计算） */
    public static final BigDecimal SKELETON_CONFIDENCE = new BigDecimal("0.50");

    /** 标题上限 60 字，与 task.title varchar(60) 一致 */
    private static final int TITLE_MAX = 60;

    private static final Logger log = LoggerFactory.getLogger(TaskSkeletonService.class);

    private final TaskRepository taskRepository;
    private final TaskRevisionRepository revisionRepository;
    private final MessageQueryFacade messageQueryFacade;
    private final ConsentFacade consentFacade;

    public TaskSkeletonService(TaskRepository taskRepository,
                               TaskRevisionRepository revisionRepository,
                               MessageQueryFacade messageQueryFacade,
                               ConsentFacade consentFacade) {
        this.taskRepository = taskRepository;
        this.revisionRepository = revisionRepository;
        this.messageQueryFacade = messageQueryFacade;
        this.consentFacade = consentFacade;
    }

    /**
     * 由事件载荷建任务骨架。
     *
     * @return true 表示本次新建了任务；重复片段或片段已不可见返回 false（幂等，不报错）
     */
    @Transactional
    public boolean createSkeleton(UUID userId,
                                  UUID messageId,
                                  String sourceType,
                                  String text,
                                  String fingerprint,
                                  java.time.OffsetDateTime capturedAt) {
        if (!consentFacade.atLeast(userId, ConsentLevel.L1)) {
            // 授权已撤回：不建任务，也不让事件无限重试
            log.info("授权不足，跳过建任务 userId={} messageId={}", userId, messageId);
            return false;
        }
        if (taskRepository.findBySourceMessageId(messageId).isPresent()) {
            return false;
        }
        Optional<MessageFragment> fragment = messageQueryFacade.byId(messageId);
        if (fragment.isEmpty() || !userId.equals(fragment.get().userId())) {
            log.warn("消息片段不存在或不属于该用户，跳过 messageId={}", messageId);
            return false;
        }

        String originText = fragment.get().text() == null ? text : fragment.get().text();
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("sourceType", sourceType != null ? sourceType : sourceOf(fragment.get()));
        evidence.put("fingerprint", fingerprint != null ? fingerprint : fragment.get().fingerprint());
        evidence.put("skeleton", true);

        Task task = new Task(UUID.randomUUID(), userId, messageId,
                deriveTitle(originText), TaskType.APPOINTMENT,
                SKELETON_CONFIDENCE, TaskStatus.CANDIDATE, evidence);

        try {
            taskRepository.saveAndFlush(task);
        } catch (DataIntegrityViolationException e) {
            // 并发重复投递：唯一索引 uq_task_fragment 已拦下。
            // 绝不能在当前事务里 return false —— 事务已被标记 rollback-only。
            // 抛出让事务回滚，由上层 MessageIngestedConsumer 当作"重复，忽略"。
            log.debug("唯一索引拦下重复任务 messageId={}，回滚交上层忽略", messageId);
            throw new DuplicateTaskException(String.valueOf(messageId), e);
        }
        revisionRepository.save(new TaskRevision(task.getId(), task.getVersion(), TaskRevision.ACTION_CREATED,
                Map.of(), Map.of("title", task.getTitle(), "status", task.getStatus().code()),
                "system:ingest"));
        return true;
    }

    private static String sourceOf(MessageFragment fragment) {
        return fragment.sourceId() == null ? null : fragment.sourceId().code();
    }

    /** 标题取原文第一行/第一句，去空白后按 code point 截到 60 字 */
    static String deriveTitle(String text) {
        String normalized = text == null ? "" : text.strip();
        if (normalized.isEmpty()) {
            return "待识别任务";
        }
        String firstLine = normalized.split("\\R", 2)[0].strip();
        String candidate = firstLine.isEmpty() ? normalized : firstLine;
        int[] points = candidate.codePoints().toArray();
        if (points.length <= TITLE_MAX) {
            return candidate;
        }
        return new String(points, 0, TITLE_MAX);
    }
}
