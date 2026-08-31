-- V2.0.0：Agent 执行模式（agent_type）持久化
-- 背景：P09 抽屉的"推理架构类型"（ReAct / Function Call）此前只存在于前端表单，
--       Agent 实体/DTO/表均无对应字段，执行端 WorkflowExecutorService 只从节点覆写
--       读取 agentType（兜底 react），导致用户选择 Function Call 永远不生效，
--       ReAct 文本协议下长参数工具（如 filesystem write_file 的 content）频繁
--       出现参数组装失败（MCPToolArgs content Field required）。
-- 本迁移打通 Agent 级 agent_type 存储链：
--   取值：react / openai_functions，默认 react（存量行为不变）
--   执行优先级：节点覆写 > Agent 配置 > 默认 react

-- 1. agent 表新增 agent_type 列
ALTER TABLE agent
    ADD COLUMN agent_type VARCHAR(16) NOT NULL DEFAULT 'react'
    CONSTRAINT chk_agent_type CHECK (agent_type IN ('react', 'openai_functions'));

COMMENT ON COLUMN agent.agent_type IS 'Agent 执行模式：react（ReAct 文本协议）/ openai_functions（原生函数调用），默认 react';
