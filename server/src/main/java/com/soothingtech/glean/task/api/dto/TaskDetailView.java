package com.soothingtech.glean.task.api.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/** 任务详情（5.7.3.4 详情示例；plan 段属排程模块，本片不返回） */
public record TaskDetailView(
        UUID id,
        String title,
        String type,
        String typeLabel,
        OffsetDateTime windowStart,
        OffsetDateTime windowEnd,
        OffsetDateTime deadline,
        UUID placeId,
        BigDecimal confidence,
        String status,
        String statusLabel,
        Map<String, Object> evidence,
        UUID sourceMessageId,
        TaskSourceView source,
        String degradedReason,
        int version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
