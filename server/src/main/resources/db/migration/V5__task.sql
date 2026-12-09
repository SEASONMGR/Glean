-- V5 任务中心（glean-task）：任务、任务修订历史
-- 依据 GitHub #19 Spec 与 #29 骨架切片；表结构见 docs/概要设计-初稿.md 5.6.2 与 docs/5.7.3接口设计.md 5.7.3.4

CREATE TABLE task (
    id                uuid PRIMARY KEY,
    user_id           uuid          NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    source_message_id uuid          NOT NULL REFERENCES message_fragment (id) ON DELETE CASCADE,
    title             varchar(60)   NOT NULL,
    type              varchar(16)   NOT NULL,
    window_start      timestamptz,
    window_end        timestamptz,
    deadline          timestamptz,
    place_id          uuid,
    confidence        numeric(3, 2) NOT NULL DEFAULT 0.00,
    status            varchar(16)   NOT NULL,
    evidence          jsonb         NOT NULL DEFAULT '{}'::jsonb,
    degraded_reason   varchar(32),
    version           int           NOT NULL DEFAULT 0,
    created_at        timestamptz   NOT NULL DEFAULT now(),
    updated_at        timestamptz   NOT NULL DEFAULT now(),
    -- 类型落库取中文 db 值（docs/contract/enums.json: TaskType.db）
    CONSTRAINT ck_task_type CHECK (type IN ('取件', '缴费', '预约', '归还', '约定')),
    -- 状态码与 enums.json: TaskStatus.db 一致（7 个值）
    CONSTRAINT ck_task_status CHECK (status IN (
        'CANDIDATE', 'PENDING_CONFIRM', 'CONFIRMED', 'SCHEDULED', 'DONE', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT ck_task_confidence CHECK (confidence >= 0 AND confidence <= 1),
    CONSTRAINT ck_task_title_len CHECK (char_length(title) BETWEEN 1 AND 60),
    CONSTRAINT ck_task_window_order CHECK (window_start IS NULL OR window_end IS NULL OR window_start <= window_end)
);

-- 一条消息片段最多生成一条任务（#19「一消息一任务」），兜底防重复建任务
CREATE UNIQUE INDEX uq_task_fragment ON task (source_message_id);
-- 游标分页：(captured_at 由关联片段提供，此处按创建时间 + id 倒序)
CREATE INDEX idx_task_user_time ON task (user_id, created_at DESC, id DESC);
CREATE INDEX idx_task_user_status ON task (user_id, status, created_at DESC);
CREATE INDEX idx_task_source_message ON task (source_message_id);

COMMENT ON TABLE task IS '任务中心收敛后的待办任务（F06–F09）';

CREATE TABLE task_revision (
    id         uuid PRIMARY KEY,
    task_id    uuid        NOT NULL REFERENCES task (id) ON DELETE CASCADE,
    version    int         NOT NULL,
    action     varchar(32) NOT NULL,
    before     jsonb       NOT NULL DEFAULT '{}'::jsonb,
    after      jsonb       NOT NULL DEFAULT '{}'::jsonb,
    actor      varchar(64),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_task_revision_version UNIQUE (task_id, version)
);

CREATE INDEX idx_task_revision_task ON task_revision (task_id, version DESC);

COMMENT ON TABLE task_revision IS '任务变更修订记录（溯源与撤销依据）';
