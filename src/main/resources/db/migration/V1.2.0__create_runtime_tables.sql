-- Phase 3a：运行时表结构（工作流执行记录）
--
-- 创建 2 张运行时表：workflow_run（工作流执行记录）/ node_run（节点执行记录）
--
-- 设计要点：
-- 1. 所有时间字段用 TIMESTAMPTZ（与 Phase 1 V1.0.0 / Phase 2 V1.1.0 一致，配合 Java OffsetDateTime）
-- 2. workflow_run.workflow_snapshot 用 JSONB 存储执行时的工作流 DAG 快照（节点 + 边 + Agent 配置），保证历史可追溯
-- 3. workflow_run.status 取值：PENDING / RUNNING / SUCCESS / FAILED / TERMINATED
-- 4. node_run.status 取值：PENDING / RUNNING / SUCCESS / FAILED / RETRYING / SKIPPED / TERMINATED
-- 5. node_run.tokens_used 用 JSONB 存储 token 用量明细，如 {"prompt_tokens":100,"completion_tokens":200,"total_tokens":300}
-- 6. node_run.tool_calls 用 JSONB 存储工具调用记录数组，保留每次工具调用的入参 / 出参 / 耗时
-- 7. 运行时表为追加型历史记录，不创建 updated_at 触发器；started_at / finished_at 由应用层显式更新
-- 8. node_run.workflow_run_id 外键 ON DELETE CASCADE，删除工作流执行记录时级联清理节点执行记录

-- ============ 工作流执行记录表 ============
CREATE TABLE workflow_run (
    id                  BIGSERIAL    PRIMARY KEY,
    workflow_id         BIGINT       NOT NULL REFERENCES workflow(id),
    workflow_snapshot   JSONB        NOT NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'RUNNING', 'SUCCESS', 'FAILED', 'TERMINATED')),
    input               TEXT,
    output              TEXT,
    total_tokens        INT          NOT NULL DEFAULT 0,
    started_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at         TIMESTAMPTZ,
    error_msg           TEXT,
    triggered_by        BIGINT       NOT NULL REFERENCES user_account(id),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_workflow_run_workflow    ON workflow_run(workflow_id);
CREATE INDEX idx_workflow_run_status      ON workflow_run(status);
CREATE INDEX idx_workflow_run_triggered_by ON workflow_run(triggered_by);

COMMENT ON TABLE workflow_run IS '工作流执行记录表，每次执行工作流时追加一条记录，快照保留执行时的 DAG 结构';
COMMENT ON COLUMN workflow_run.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN workflow_run.workflow_id IS '工作流 ID，外键引用 workflow.id（注意：不级联删除，保留历史）';
COMMENT ON COLUMN workflow_run.workflow_snapshot IS '执行时的工作流 DAG 快照 JSON，含节点 / 边 / Agent 配置，确保历史可追溯';
COMMENT ON COLUMN workflow_run.status IS '执行状态：PENDING（待执行）/ RUNNING（执行中）/ SUCCESS（成功）/ FAILED（失败）/ TERMINATED（已终止）';
COMMENT ON COLUMN workflow_run.input IS '工作流输入文本，用户触发时提交的原始输入';
COMMENT ON COLUMN workflow_run.output IS '工作流最终输出文本（终末节点的输出）';
COMMENT ON COLUMN workflow_run.total_tokens IS '本次执行累计消耗的 token 总数（所有节点之和）';
COMMENT ON COLUMN workflow_run.started_at IS '执行开始时间（UTC，带时区），由应用层在进入 RUNNING 时写入';
COMMENT ON COLUMN workflow_run.finished_at IS '执行结束时间（UTC，带时区），由应用层在进入终态（SUCCESS/FAILED/TERMINATED）时写入';
COMMENT ON COLUMN workflow_run.error_msg IS '失败或终止时的错误信息，便于排障';
COMMENT ON COLUMN workflow_run.triggered_by IS '触发执行的用户 ID，外键引用 user_account.id';
COMMENT ON COLUMN workflow_run.created_at IS '记录创建时间（UTC，带时区）';

-- ============ 节点执行记录表 ============
CREATE TABLE node_run (
    id              BIGSERIAL    PRIMARY KEY,
    workflow_run_id BIGINT       NOT NULL REFERENCES workflow_run(id) ON DELETE CASCADE,
    node_key        VARCHAR(50)  NOT NULL,
    agent_id        BIGINT       REFERENCES agent(id),
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'RUNNING', 'SUCCESS', 'FAILED', 'RETRYING', 'SKIPPED', 'TERMINATED')),
    input_context   JSONB,
    output          TEXT,
    tokens_used     JSONB,
    tool_calls      JSONB,
    retry_count     INT          NOT NULL DEFAULT 0,
    started_at      TIMESTAMPTZ,
    finished_at     TIMESTAMPTZ,
    error_msg       TEXT,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_node_run_workflow_run        ON node_run(workflow_run_id);
CREATE INDEX idx_node_run_status              ON node_run(status);
CREATE INDEX idx_node_run_workflow_run_status ON node_run(workflow_run_id, status);

COMMENT ON TABLE node_run IS '节点执行记录表，记录工作流中每个节点的单次执行情况，支持重试多次写入';
COMMENT ON COLUMN node_run.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN node_run.workflow_run_id IS '所属工作流执行记录 ID，外键引用 workflow_run.id，删除时级联';
COMMENT ON COLUMN node_run.node_key IS '节点标识，对应该次执行工作流快照中的 node_key，如 researcher / analyst';
COMMENT ON COLUMN node_run.agent_id IS '执行的 Agent ID，外键引用 agent.id（可为空，如条件分支节点）';
COMMENT ON COLUMN node_run.status IS '执行状态：PENDING（待执行）/ RUNNING（执行中）/ SUCCESS（成功）/ FAILED（失败）/ RETRYING（重试中）/ SKIPPED（跳过）/ TERMINATED（已终止）';
COMMENT ON COLUMN node_run.input_context IS '节点输入上下文 JSON，含上游节点输出聚合 / 模板渲染结果';
COMMENT ON COLUMN node_run.output IS '节点输出文本（Agent 的最终回复或条件分支的判断结果）';
COMMENT ON COLUMN node_run.tokens_used IS '本次节点执行的 token 用量明细 JSON，如 {"prompt_tokens":100,"completion_tokens":200,"total_tokens":300}';
COMMENT ON COLUMN node_run.tool_calls IS '工具调用记录 JSON 数组，每次调用含工具名 / 入参 / 出参 / 耗时等字段';
COMMENT ON COLUMN node_run.retry_count IS '已重试次数，从 0 开始，每次进入 RETRYING 时递增';
COMMENT ON COLUMN node_run.started_at IS '节点执行开始时间（UTC，带时区），由应用层在进入 RUNNING 时写入';
COMMENT ON COLUMN node_run.finished_at IS '节点执行结束时间（UTC，带时区），由应用层在进入终态时写入';
COMMENT ON COLUMN node_run.error_msg IS '失败或终止时的错误信息，便于排障';
COMMENT ON COLUMN node_run.created_at IS '记录创建时间（UTC，带时区）';
