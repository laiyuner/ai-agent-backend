-- Phase 2：配置类 CRUD 表结构
--
-- 创建 7 张配置表：agent / mcp_server / agent_mcp / workflow / workflow_node / workflow_edge / llm_provider_config
--
-- 设计要点：
-- 1. 所有时间字段用 TIMESTAMPTZ（与 Phase 1 一致，配合 Java OffsetDateTime）
-- 2. owner_id 外键引用 user_account(id)，表示资源所有者
-- 3. is_public 控制资源是否对其他用户可见
-- 4. JSONB 字段存储灵活结构（llm_params / args / env_vars / enabled_tools）
-- 5. llm_provider_config.api_key_encrypted 用 BYTEA 存储 AES-256-GCM 加密后的 API Key
-- 6. 每张表都有 update_updated_at() 触发器自动维护 updated_at

-- ============ Agent 配置表 ============
CREATE TABLE agent (
    id               BIGSERIAL    PRIMARY KEY,
    name             VARCHAR(100) NOT NULL,
    description      TEXT,
    system_prompt    TEXT         NOT NULL,
    llm_provider     VARCHAR(50)  NOT NULL,
    llm_model        VARCHAR(50)  NOT NULL,
    llm_params       JSONB        NOT NULL DEFAULT '{}',
    retry_count      INT          NOT NULL DEFAULT 3,
    retry_backoff_ms BIGINT       NOT NULL DEFAULT 1000,
    timeout_ms       INT          NOT NULL DEFAULT 60000,
    owner_id         BIGINT       NOT NULL REFERENCES user_account(id),
    is_public        BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_agent_owner  ON agent(owner_id);
CREATE INDEX idx_agent_public ON agent(is_public) WHERE is_public = TRUE;

COMMENT ON TABLE agent IS 'Agent 配置表，定义 Agent 的 LLM 参数、系统提示词、重试策略等';
COMMENT ON COLUMN agent.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN agent.name IS 'Agent 名称，同一用户范围内建议唯一';
COMMENT ON COLUMN agent.description IS 'Agent 描述，用于管理界面展示';
COMMENT ON COLUMN agent.system_prompt IS '系统提示词，定义 Agent 的角色和行为规范';
COMMENT ON COLUMN agent.llm_provider IS 'LLM 供应商标识，如 zhipu / deepseek / openai';
COMMENT ON COLUMN agent.llm_model IS 'LLM 模型名，如 glm-4-flash / deepseek-chat';
COMMENT ON COLUMN agent.llm_params IS 'LLM 调用参数 JSON，如 {"temperature":0.7,"max_tokens":2000}';
COMMENT ON COLUMN agent.retry_count IS 'LLM 调用失败时的最大重试次数';
COMMENT ON COLUMN agent.retry_backoff_ms IS '重试退避基准毫秒数，指数退避：backoff * 2^(retry-1)';
COMMENT ON COLUMN agent.timeout_ms IS '单次 LLM 调用超时毫秒数';
COMMENT ON COLUMN agent.owner_id IS '所有者用户 ID，外键引用 user_account.id';
COMMENT ON COLUMN agent.is_public IS '是否公开（TRUE=所有用户可见可用，FALSE=仅 owner 可见）';
COMMENT ON COLUMN agent.created_at IS '记录创建时间（UTC，带时区）';
COMMENT ON COLUMN agent.updated_at IS '记录最后更新时间（UTC，带时区），由触发器自动维护';

-- ============ MCP 服务器表 ============
CREATE TABLE mcp_server (
    id              BIGSERIAL    PRIMARY KEY,
    name            VARCHAR(100) NOT NULL,
    description     TEXT,
    transport_type  VARCHAR(20)  NOT NULL CHECK (transport_type IN ('stdio', 'sse')),
    command         VARCHAR(500),
    args            JSONB,
    env_vars        JSONB,
    url             VARCHAR(500),
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    owner_id        BIGINT       NOT NULL REFERENCES user_account(id),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_mcp_transport CHECK (
        (transport_type = 'stdio' AND command IS NOT NULL) OR
        (transport_type = 'sse' AND url IS NOT NULL)
    )
);

CREATE INDEX idx_mcp_server_owner ON mcp_server(owner_id);

COMMENT ON TABLE mcp_server IS 'MCP 服务器配置表，定义外部工具服务的连接方式';
COMMENT ON COLUMN mcp_server.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN mcp_server.name IS 'MCP 服务器名称，同一用户范围内建议唯一';
COMMENT ON COLUMN mcp_server.description IS 'MCP 服务器描述';
COMMENT ON COLUMN mcp_server.transport_type IS '传输类型：stdio（子进程）或 sse（HTTP 流）';
COMMENT ON COLUMN mcp_server.command IS 'stdio 传输时的启动命令，如 npx / python';
COMMENT ON COLUMN mcp_server.args IS 'stdio 传输时的命令参数 JSON 数组，如 ["-y","@mcp/server-brave-search"]';
COMMENT ON COLUMN mcp_server.env_vars IS '环境变量 JSON 对象，敏感值（如 API Key）应加密存储';
COMMENT ON COLUMN mcp_server.url IS 'sse 传输时的服务器 URL';
COMMENT ON COLUMN mcp_server.enabled IS '是否启用（FALSE 时不会被 Agent 调用）';
COMMENT ON COLUMN mcp_server.owner_id IS '所有者用户 ID，外键引用 user_account.id';
COMMENT ON COLUMN mcp_server.created_at IS '记录创建时间（UTC，带时区）';
COMMENT ON COLUMN mcp_server.updated_at IS '记录最后更新时间（UTC，带时区），由触发器自动维护';

-- ============ Agent 与 MCP 服务器关联表 ============
CREATE TABLE agent_mcp (
    agent_id        BIGINT       NOT NULL REFERENCES agent(id) ON DELETE CASCADE,
    mcp_server_id   BIGINT       NOT NULL REFERENCES mcp_server(id) ON DELETE CASCADE,
    enabled_tools   JSONB        NOT NULL DEFAULT '[]',
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (agent_id, mcp_server_id)
);

CREATE INDEX idx_agent_mcp_agent ON agent_mcp(agent_id);
CREATE INDEX idx_agent_mcp_mcp_server ON agent_mcp(mcp_server_id);

COMMENT ON TABLE agent_mcp IS 'Agent 与 MCP 服务器关联表，多对多关系';
COMMENT ON COLUMN agent_mcp.agent_id IS 'Agent ID，外键引用 agent.id，删除时级联';
COMMENT ON COLUMN agent_mcp.mcp_server_id IS 'MCP 服务器 ID，外键引用 mcp_server.id，删除时级联';
COMMENT ON COLUMN agent_mcp.enabled_tools IS '启用的工具名列表 JSON 数组，空数组表示启用该 MCP 的全部工具';
COMMENT ON COLUMN agent_mcp.created_at IS '关联创建时间（UTC，带时区）';

-- ============ 工作流表 ============
CREATE TABLE workflow (
    id           BIGSERIAL    PRIMARY KEY,
    name         VARCHAR(100) NOT NULL,
    description  TEXT,
    status       VARCHAR(20)  NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    version      INT          NOT NULL DEFAULT 1,
    owner_id     BIGINT       NOT NULL REFERENCES user_account(id),
    is_public    BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_workflow_owner  ON workflow(owner_id);
CREATE INDEX idx_workflow_status ON workflow(status);

COMMENT ON TABLE workflow IS '工作流配置表，定义 DAG 工作流的元信息';
COMMENT ON COLUMN workflow.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN workflow.name IS '工作流名称';
COMMENT ON COLUMN workflow.description IS '工作流描述';
COMMENT ON COLUMN workflow.status IS '状态：DRAFT（草稿）/ PUBLISHED（已发布，可执行）/ ARCHIVED（已归档）';
COMMENT ON COLUMN workflow.version IS '版本号，每次发布递增';
COMMENT ON COLUMN workflow.owner_id IS '所有者用户 ID，外键引用 user_account.id';
COMMENT ON COLUMN workflow.is_public IS '是否公开（TRUE=所有用户可见可用）';
COMMENT ON COLUMN workflow.created_at IS '记录创建时间（UTC，带时区）';
COMMENT ON COLUMN workflow.updated_at IS '记录最后更新时间（UTC，带时区），由触发器自动维护';

-- ============ 工作流节点表 ============
CREATE TABLE workflow_node (
    id              BIGSERIAL    PRIMARY KEY,
    workflow_id     BIGINT       NOT NULL REFERENCES workflow(id) ON DELETE CASCADE,
    node_key        VARCHAR(50)  NOT NULL,
    agent_id        BIGINT       REFERENCES agent(id),
    input_strategy  VARCHAR(20)  NOT NULL DEFAULT 'ALL'
        CHECK (input_strategy IN ('ALL', 'LATEST', 'CUSTOM')),
    input_template  TEXT,
    condition       TEXT,
    position_x      INT          NOT NULL DEFAULT 0,
    position_y      INT          NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (workflow_id, node_key)
);

CREATE INDEX idx_workflow_node_workflow ON workflow_node(workflow_id);
CREATE INDEX idx_workflow_node_agent    ON workflow_node(agent_id);

COMMENT ON TABLE workflow_node IS '工作流节点表，每个节点对应一个 Agent 执行步骤';
COMMENT ON COLUMN workflow_node.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN workflow_node.workflow_id IS '工作流 ID，外键引用 workflow.id，删除时级联';
COMMENT ON COLUMN workflow_node.node_key IS '节点唯一标识，在同一工作流内唯一，如 researcher / analyst';
COMMENT ON COLUMN workflow_node.agent_id IS '关联的 Agent ID，外键引用 agent.id（可为空，如条件分支节点）';
COMMENT ON COLUMN workflow_node.input_strategy IS '上下文聚合策略：ALL（全部上游）/ LATEST（仅最近一个上游）/ CUSTOM（自定义模板）';
COMMENT ON COLUMN workflow_node.input_template IS 'CUSTOM 策略时的模板文本，用占位符 node_key.output 引用上游节点输出';
COMMENT ON COLUMN workflow_node.condition IS '条件表达式，用于条件分支节点（如 result.contains("yes")）';
COMMENT ON COLUMN workflow_node.position_x IS '画布 X 坐标（前端 Vue Flow 可视化用）';
COMMENT ON COLUMN workflow_node.position_y IS '画布 Y 坐标（前端 Vue Flow 可视化用）';
COMMENT ON COLUMN workflow_node.created_at IS '记录创建时间（UTC，带时区）';
COMMENT ON COLUMN workflow_node.updated_at IS '记录最后更新时间（UTC，带时区），由触发器自动维护';

-- ============ 工作流边表 ============
CREATE TABLE workflow_edge (
    id               BIGSERIAL    PRIMARY KEY,
    workflow_id      BIGINT       NOT NULL REFERENCES workflow(id) ON DELETE CASCADE,
    source_node_key  VARCHAR(50)  NOT NULL,
    target_node_key  VARCHAR(50)  NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (workflow_id, source_node_key, target_node_key),
    CONSTRAINT chk_no_self_edge CHECK (source_node_key <> target_node_key)
);

CREATE INDEX idx_workflow_edge_workflow ON workflow_edge(workflow_id);
CREATE INDEX idx_workflow_edge_source   ON workflow_edge(source_node_key);
CREATE INDEX idx_workflow_edge_target   ON workflow_edge(target_node_key);

COMMENT ON TABLE workflow_edge IS '工作流边表，定义节点之间的有向连接（DAG 边）';
COMMENT ON COLUMN workflow_edge.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN workflow_edge.workflow_id IS '工作流 ID，外键引用 workflow.id，删除时级联';
COMMENT ON COLUMN workflow_edge.source_node_key IS '源节点 key，数据流向的起点';
COMMENT ON COLUMN workflow_edge.target_node_key IS '目标节点 key，数据流向的终点';
COMMENT ON COLUMN workflow_edge.created_at IS '关联创建时间（UTC，带时区）';

-- ============ LLM 配置表 ============
CREATE TABLE llm_provider_config (
    id                  BIGSERIAL    PRIMARY KEY,
    provider            VARCHAR(50)  NOT NULL UNIQUE,
    api_key_encrypted   BYTEA        NOT NULL,
    base_url            VARCHAR(500),
    enabled             BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE llm_provider_config IS 'LLM 供应商配置表，存储加密的 API Key 和连接参数';
COMMENT ON COLUMN llm_provider_config.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN llm_provider_config.provider IS '供应商标识，全局唯一，如 zhipu / deepseek / openai';
COMMENT ON COLUMN llm_provider_config.api_key_encrypted IS 'AES-256-GCM 加密后的 API Key（BYTEA），解密后用于调用 LLM API';
COMMENT ON COLUMN llm_provider_config.base_url IS 'LLM API 基础 URL，为空时使用供应商默认 URL';
COMMENT ON COLUMN llm_provider_config.enabled IS '是否启用（FALSE 时无法被 Agent 使用）';
COMMENT ON COLUMN llm_provider_config.created_at IS '记录创建时间（UTC，带时区）';
COMMENT ON COLUMN llm_provider_config.updated_at IS '记录最后更新时间（UTC，带时区），由触发器自动维护';

-- ============ 触发器：自动更新 updated_at ============
-- update_updated_at() 函数已在 V1.0.0 中创建，此处只创建触发器

CREATE TRIGGER trg_agent_updated_at BEFORE UPDATE ON agent
    FOR EACH ROW EXECUTE FUNCTION update_updated_at();

CREATE TRIGGER trg_mcp_server_updated_at BEFORE UPDATE ON mcp_server
    FOR EACH ROW EXECUTE FUNCTION update_updated_at();

CREATE TRIGGER trg_workflow_updated_at BEFORE UPDATE ON workflow
    FOR EACH ROW EXECUTE FUNCTION update_updated_at();

CREATE TRIGGER trg_workflow_node_updated_at BEFORE UPDATE ON workflow_node
    FOR EACH ROW EXECUTE FUNCTION update_updated_at();

CREATE TRIGGER trg_llm_provider_config_updated_at BEFORE UPDATE ON llm_provider_config
    FOR EACH ROW EXECUTE FUNCTION update_updated_at();
