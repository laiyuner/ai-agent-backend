-- ============================================================
-- V1.3.1 内置 MCP 服务器配置
-- 提供 3 个免费开源的 MCP 服务器（SSE 模式），开箱即用
-- 用户需在服务器上启动对应的 MCP 服务进程
-- ============================================================

-- 3 个 MCP 服务器均使用 SSE 传输模式
-- SSE 模式下 url 字段必填，command/args 为 NULL

-- 1. DuckDuckGo 搜索（通过 Supergateway 桥接为 SSE）
--    完全免费，无需 API Key
--    启动命令: npx -y supergateway --stdio "uvx duckduckgo-mcp-server" --port 8765 --baseUrl http://localhost:8765
--    提供工具: search（网页搜索）、fetch_content（抓取网页内容）
INSERT INTO mcp_server (name, description, transport_type, command, args, env_vars, url, enabled, owner_id) VALUES (
    'DuckDuckGo 搜索',
    '免费网页搜索服务，无需 API Key。通过 Supergateway 桥接为 SSE 模式。提供 search（网页搜索）和 fetch_content（抓取网页内容）两个工具。启动命令: npx -y supergateway --stdio "uvx duckduckgo-mcp-server" --port 8765 --baseUrl http://localhost:8765',
    'sse',
    NULL,
    NULL,
    NULL,
    'http://localhost:8765/sse',
    TRUE,
    1
);

-- 2. 网页内容抓取（官方 Fetch Server，通过 Supergateway 桥接为 SSE）
--    完全免费，无需 API Key
--    启动命令: npx -y supergateway --stdio "uvx mcp-server-fetch" --port 8766 --baseUrl http://localhost:8766
--    提供工具: fetch（抓取网页内容并转为 Markdown）
INSERT INTO mcp_server (name, description, transport_type, command, args, env_vars, url, enabled, owner_id) VALUES (
    '网页内容抓取',
    'MCP 官方 Fetch Server，抓取网页内容并转为适合 LLM 使用的 Markdown 格式。通过 Supergateway 桥接为 SSE 模式。启动命令: npx -y supergateway --stdio "uvx mcp-server-fetch" --port 8766 --baseUrl http://localhost:8766',
    'sse',
    NULL,
    NULL,
    NULL,
    'http://localhost:8766/sse',
    TRUE,
    1
);

-- 3. 时间日期工具（官方 Time Server，通过 Supergateway 桥接为 SSE）
--    完全免费，无需 API Key
--    启动命令: npx -y supergateway --stdio "uvx mcp-server-time" --port 8767 --baseUrl http://localhost:8767
--    提供工具: get_current_time（获取指定时区当前时间）、convert_time（时区转换）
INSERT INTO mcp_server (name, description, transport_type, command, args, env_vars, url, enabled, owner_id) VALUES (
    '时间日期工具',
    'MCP 官方 Time Server，提供时区查询和时间转换功能。通过 Supergateway 桥接为 SSE 模式。启动命令: npx -y supergateway --stdio "uvx mcp-server-time" --port 8767 --baseUrl http://localhost:8767',
    'sse',
    NULL,
    NULL,
    NULL,
    'http://localhost:8767/sse',
    TRUE,
    1
);

-- ============================================================
-- 给 Researcher Agent 绑定搜索工具（agent_mcp 关联表）
-- ============================================================

-- 找到 Researcher Agent 和 DuckDuckGo 搜索 MCP 的 ID
-- Researcher Agent: 内置工作流中第一个 Agent（name='Researcher'）
-- DuckDuckGo 搜索: 刚插入的第一个 MCP 服务器
INSERT INTO agent_mcp (agent_id, mcp_server_id, created_at)
SELECT a.id, m.id, CURRENT_TIMESTAMP
FROM agent a, mcp_server m
WHERE a.name = 'Researcher' AND m.name = 'DuckDuckGo 搜索'
ON CONFLICT DO NOTHING;

-- 给 Researcher Agent 绑定网页内容抓取工具
INSERT INTO agent_mcp (agent_id, mcp_server_id, created_at)
SELECT a.id, m.id, CURRENT_TIMESTAMP
FROM agent a, mcp_server m
WHERE a.name = 'Researcher' AND m.name = '网页内容抓取'
ON CONFLICT DO NOTHING;

-- ============================================================
-- 说明
-- ============================================================
-- 1. 以上 3 个 MCP 服务器均使用 SSE 传输模式，需要在服务器上启动对应进程
-- 2. 启动前需安装 Node.js（npx 命令）和 Python（uvx 命令）
-- 3. 如果没有 uvx，先安装: pip install uv
-- 4. Supergateway 会将 stdio 模式的 MCP 服务器转为 SSE 模式
-- 5. 端口 8765/8766/8767 可根据实际情况修改，需与数据库中 url 保持一致
-- 6. 如果 MCP 服务器未启动，Agent 执行时会跳过工具，走直接 LLM 调用模式
