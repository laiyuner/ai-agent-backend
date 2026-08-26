-- ============================================================================
-- V1.5.2 为预置 Agent 绑定 MCP 工具（agent_mcp 关联）
--
-- 绑定方案（按各 Agent 职责匹配工具）：
--   1. Researcher  + MCP 测试服务器   -> 链路验证入口（echo 等工具，随时可解绑）
--   2. Researcher  + 知识图谱记忆     -> 调研时积累知识节点，供后续节点检索
--   3. Analyst     + 顺序思维         -> 深度分析时分步推理
--   4. Writer      + 文件系统         -> 可将最终报告写入本地文件
--
-- 说明：
--   - enabled_tools 为 NULL 表示启用该 MCP 服务器的全部工具；
--     工具越多 ReAct 提示词越大（LLM 每轮都携带全部工具描述），
--     正式使用建议在前端按需收窄白名单
--   - 绑定 MCP 后，对应节点从「单轮直调」变为「ReAct 多轮工具循环」，
--     首次执行需拉起 MCP 子进程（预热 npm 缓存后为秒级）
--   - 「文件系统」服务器默认停用且目录是占位路径：
--     需先在 MCP 管理页把 args 目录改为真实路径并启用，Writer 节点才会实际用到它
-- ============================================================================

-- 1. Researcher + MCP 测试服务器（链路验证入口）
INSERT INTO agent_mcp (agent_id, mcp_server_id, created_at)
SELECT a.id, m.id, CURRENT_TIMESTAMP
FROM agent a, mcp_server m
WHERE a.name = 'Researcher' AND m.name = 'MCP 测试服务器'
ON CONFLICT DO NOTHING;

-- 2. Researcher + 知识图谱记忆（调研积累知识节点）
INSERT INTO agent_mcp (agent_id, mcp_server_id, created_at)
SELECT a.id, m.id, CURRENT_TIMESTAMP
FROM agent a, mcp_server m
WHERE a.name = 'Researcher' AND m.name = '知识图谱记忆'
ON CONFLICT DO NOTHING;

-- 3. Analyst + 顺序思维（分步推理）
INSERT INTO agent_mcp (agent_id, mcp_server_id, created_at)
SELECT a.id, m.id, CURRENT_TIMESTAMP
FROM agent a, mcp_server m
WHERE a.name = 'Analyst' AND m.name = '顺序思维'
ON CONFLICT DO NOTHING;

-- 4. Writer + 文件系统（报告落盘）
INSERT INTO agent_mcp (agent_id, mcp_server_id, created_at)
SELECT a.id, m.id, CURRENT_TIMESTAMP
FROM agent a, mcp_server m
WHERE a.name = 'Writer' AND m.name = '文件系统'
ON CONFLICT DO NOTHING;
