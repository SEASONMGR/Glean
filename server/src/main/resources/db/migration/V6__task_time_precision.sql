-- V6 任务中心（glean-task）：时间精度列（#31 时间表达式归一化）
-- 只给 task 表增列，不改已有列类型、不删除任何列

ALTER TABLE task ADD COLUMN time_precision varchar(16);

ALTER TABLE task ADD CONSTRAINT ck_task_time_precision
    CHECK (time_precision IS NULL OR time_precision IN ('DAY', 'HOUR', 'MINUTE', 'RANGE', 'UNKNOWN'));

COMMENT ON COLUMN task.time_precision IS
    '时间表达式解析精度：#31 TimeExpressionParser 输出；DAY/HOUR/MINUTE 为确定值，RANGE 为区间，UNKNOWN 为说不清';
