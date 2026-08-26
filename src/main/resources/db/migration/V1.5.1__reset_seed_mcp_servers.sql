-- ============================================================================
-- V1.5.1 重置 MCP 服务器种子数据（废弃手动 SSE 桥接，改用 stdio 自动拉起）
--
-- 背景：
--   V1.3.1 预置的 3 个 MCP 服务器为 SSE 模式（localhost:8765-8767），
--   要求用户手动执行 supergateway 桥接命令启动（还依赖 uvx / 海外网络），
--   实际使用中几乎不可用：
--   - DuckDuckGo 国内网络不通
--   - 手动启动进程与平台生命周期脱节（重启后忘启、端口漂移）
--   - stdio 服务器手动启动后只会等待 stdin，命令行"没反应"是正常现象，
--     但对使用者造成极大困惑
--
-- 新方案：
--   全部改为 stdio 传输。stdio 模式下 MCP 服务器由 Python 运行时
--   （MCP 客户端）按本表配置自动 spawn 为子进程，请求结束不销毁
--   （会话池复用，见 mcp_session_pool.py），空闲 10 分钟自动回收。
--   用户不需要手动启动任何进程。
--
-- 清理：删除全部旧 MCP 服务器（agent_mcp 关联已在 V1.5.0 删除 Agent 时级联清空）
--
-- 预置 4 个官方服务器：
--   1. everything            启用   官方测试服务器（验证 MCP 链路用）
--   2. sequential-thinking   启用   结构化思维链（纯本地，零依赖）
--   3. memory                启用   知识图谱记忆（纯本地，零依赖）
--   4. filesystem            停用   本地文件读写（需先改成你自己的目录再启用，
--                                  目录不存在时服务器会启动失败，故默认停用）
--
-- 依赖：运行 Python 服务的机器需有 Node.js（npx）。
-- 首次连接会经 npx 下载包，建议提前手动预热一次 npm 缓存：
--   npx -y @modelcontextprotocol/server-everything   （跑起来后 Ctrl+C 即可）
-- ============================================================================

-- 清空旧 MCP 配置（含不可用的 SSE 桥接服务器和用户试验性配置）
DELETE FROM mcp_server;

-- 1. 官方测试服务器：验证 MCP 全链路是否打通（echo / add / 等工具）
INSERT INTO mcp_server (name, description, transport_type, command, args, env_vars, url, enabled, owner_id) VALUES (
    'MCP 测试服务器',
    '官方 Everything 测试服务器，提供 echo、add、sampleLLM 等工具。用于验证 MCP 链路：把它绑定到任一 Agent 后运行，Python 日志出现「建连成功」即整条链路正常。由 Python 端自动启动，无需手动运行。',
    'stdio',
    'npx',
    '["-y", "@modelcontextprotocol/server-everything"]'::jsonb,
    NULL,
    NULL,
    TRUE,
    (SELECT id FROM user_account WHERE username = 'admin')
);

-- 2. 官方顺序思维服务器：结构化分步推理（纯本地，无外部依赖）
INSERT INTO mcp_server (name, description, transport_type, command, args, env_vars, url, enabled, owner_id) VALUES (
    '顺序思维',
    '官方 Sequential Thinking 服务器，提供结构化分步推理工具（sequentialthinking）。纯本地运行，无外部网络依赖，适合作为 Agent 的通用思考辅助工具。由 Python 端自动启动，无需手动运行。',
    'stdio',
    'npx',
    '["-y", "@modelcontextprotocol/server-sequential-thinking"]'::jsonb,
    NULL,
    NULL,
    TRUE,
    (SELECT id FROM user_account WHERE username = 'admin')
);

-- 3. 官方知识图谱记忆服务器：跨节点持久记忆（纯本地，数据存于内存 + JSON 文件）
INSERT INTO mcp_server (name, description, transport_type, command, args, env_vars, url, enabled, owner_id) VALUES (
    '知识图谱记忆',
    '官方 Memory 服务器，基于知识图谱的记忆工具（create_entities / search_nodes 等），可让多 Agent 工作流共享和积累记忆。纯本地运行。由 Python 端自动启动，无需手动运行。',
    'stdio',
    'npx',
    '["-y", "@modelcontextprotocol/server-memory"]'::jsonb,
    NULL,
    NULL,
    TRUE,
    (SELECT id FROM user_account WHERE username = 'admin')
);

-- 4. 官方文件系统服务器：读写指定目录文件
--    注意：args 中的目录必须真实存在（服务器启动时校验，不存在则启动失败），
--    默认停用，请先把目录改成自己的路径再启用。
INSERT INTO mcp_server (name, description, transport_type, command, args, env_vars, url, enabled, owner_id) VALUES (
    '文件系统',
    '官方 Filesystem 服务器，提供 read_file / write_file / list_directory / search_files 等工具。默认停用：args 中的目录是 MCP 可访问的根目录（只能读写该目录内文件），请先改为实际存在的路径再启用。由 Python 端自动启动，无需手动运行。',
    'stdio',
    'npx',
    '["-y", "@modelcontextprotocol/server-filesystem", "C:\\\\mcp-workspace"]'::jsonb,
    NULL,
    NULL,
    FALSE,
    (SELECT id FROM user_account WHERE username = 'admin')
);

-- 说明：
-- 1. stdio 服务器由 Python 运行时按本表 command/args 自动 spawn，无需任何手动启动
-- 2. 会话池空闲回收：10 分钟无请求自动关闭子进程，下次请求重新拉起（秒级，npm 缓存已热时）
-- 3. Agent 与 MCP 的绑定（agent_mcp）不预置，请在前端 Agent 编辑抽屉中勾选需要的工具
-- 4. 如需接入远程/自建 MCP 服务，transport_type 用 sse 并填写 url（此时才需要服务端自行部署）
