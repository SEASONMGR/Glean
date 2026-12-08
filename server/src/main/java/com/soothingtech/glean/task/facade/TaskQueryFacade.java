package com.soothingtech.glean.task.facade;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 任务中心读侧门面（只读，供 view 等模块使用） */
public interface TaskQueryFacade {

    Optional<TaskView> byId(UUID userId, UUID taskId);

    /** @param status TaskStatus 的 code，为空表示不筛选 */
    List<TaskView> query(UUID userId, String status, int limit);
}
