package com.soothingtech.glean.task.api.dto;

import java.util.List;

/** 游标分页结果：nextCursor 为 null 表示没有下一页 */
public record TaskPageView(
        List<TaskListItemView> items,
        String nextCursor
) {
}
