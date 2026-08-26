-- ============================================================================
-- V1.4.0 节点类型持久化 + 节点级 Agent 配置覆盖
--
-- 变更内容：
--   1. 修复 BUG（节点类型/标签丢失）：workflow_node 原先没有 node_type 和 name 列，
--      前端保存工作流时提交的节点类型（START/END/AGENT/TOOL/CONDITION）与显示名称
--      被 WorkflowNodeRequest 静默丢弃，保存后重新加载，所有节点在前端退化为
--      agentNode、标签退化为"算子节点"。本迁移补充两列。
--   2. 新增功能（节点级 Agent 配置覆盖）：右侧抽屉中的"覆写 System Prompt /
--      超时阈值 / 重试次数"等配置此前仅存在于前端内存，未持久化也未参与执行。
--      新增 agent_override JSONB 列存储覆盖项，执行时按「节点覆写 > Agent 全局配置」
--      合并。为空（NULL）时行为与历史完全一致（向后兼容）。
--
-- agent_override 的 JSON 结构约定（键均可省略，省略即回退 Agent 全局配置）：
--   {
--     "systemPrompt": "覆盖后的系统提示词",
--     "llmProvider":  "zhipu",
--     "llmModel":     "glm-4-flash",
--     "llmParams":    { "temperature": 0.2, "max_tokens": 4000 },
--     "retryCount":   1,
--     "timeoutMs":    30000,
--     "agentType":    "react"
--   }
-- ============================================================================

-- 1. 节点类型列（历史数据统一回填为 AGENT，再按条件表达式修正条件节点）
ALTER TABLE workflow_node ADD COLUMN node_type VARCHAR(20) NOT NULL DEFAULT 'AGENT';

UPDATE workflow_node
SET node_type = 'CONDITION'
WHERE condition IS NOT NULL AND agent_id IS NULL;

ALTER TABLE workflow_node ADD CONSTRAINT chk_workflow_node_type
    CHECK (node_type IN ('START', 'END', 'AGENT', 'TOOL', 'CONDITION'));

-- 2. 节点显示名称列（画布标签，此前仅存于前端）
ALTER TABLE workflow_node ADD COLUMN name VARCHAR(100);

-- 3. 节点级 Agent 配置覆盖列
ALTER TABLE workflow_node ADD COLUMN agent_override JSONB;

COMMENT ON COLUMN workflow_node.node_type IS '节点类型：START（触发器）/ END（终点）/ AGENT（智能体）/ TOOL（MCP 工具）/ CONDITION（条件分支），默认 AGENT';
COMMENT ON COLUMN workflow_node.name IS '节点显示名称（画布标签），可空，空时前端回退使用 node_key';
COMMENT ON COLUMN workflow_node.agent_override IS '节点级 Agent 配置覆盖（JSONB，键：systemPrompt/llmProvider/llmModel/llmParams/retryCount/timeoutMs/agentType），为空时使用 Agent 全局配置';
