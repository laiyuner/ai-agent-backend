-- 内置角色
INSERT INTO role (name, description, is_builtin) VALUES
    ('ADMIN', '系统管理员，全部权限', TRUE),
    ('DEVELOPER', '开发者，可创建和管理自己的资源', TRUE),
    ('VIEWER', '查看者，只读权限', TRUE);

-- 权限定义
INSERT INTO permission (code, resource, action, description) VALUES
    ('user:create',         'user',         'create',         '创建用户'),
    ('user:read',           'user',         'read',           '查看用户'),
    ('user:update',         'user',         'update',         '更新用户'),
    ('user:delete',         'user',         'delete',         '删除用户'),
    ('user:assign_role',    'user',         'assign_role',    '分配角色'),
    ('user:reset_password', 'user',         'reset_password', '重置密码'),
    ('role:read',           'role',         'read',           '查看角色'),
    ('permission:read',     'permission',   'read',           '查看权限'),
    ('agent:create',        'agent',        'create',         '创建 Agent'),
    ('agent:read',          'agent',        'read',           '查看 Agent'),
    ('agent:update',        'agent',        'update',         '更新 Agent'),
    ('agent:delete',        'agent',        'delete',         '删除 Agent'),
    ('agent:clone',         'agent',        'clone',          '克隆 Agent'),
    ('workflow:create',     'workflow',     'create',         '创建工作流'),
    ('workflow:read',       'workflow',     'read',           '查看工作流'),
    ('workflow:update',     'workflow',     'update',         '更新工作流'),
    ('workflow:delete',     'workflow',     'delete',         '删除工作流'),
    ('workflow:execute',    'workflow',     'execute',        '执行工作流'),
    ('workflow:clone',      'workflow',     'clone',          '克隆工作流'),
    ('workflow:validate',   'workflow',     'validate',       '校验工作流'),
    ('mcp_server:create',   'mcp_server',   'create',         '创建 MCP 服务器'),
    ('mcp_server:read',     'mcp_server',   'read',           '查看 MCP 服务器'),
    ('mcp_server:update',   'mcp_server',   'update',         '更新 MCP 服务器'),
    ('mcp_server:delete',   'mcp_server',   'delete',         '删除 MCP 服务器'),
    ('mcp_server:test',     'mcp_server',   'test',           '测试 MCP 连接'),
    ('llm_provider:read',   'llm_provider', 'read',           '查看 LLM 配置'),
    ('llm_provider:update', 'llm_provider', 'update',         '更新 LLM 配置'),
    ('llm_provider:test',   'llm_provider', 'test',           '测试 LLM 配置'),
    ('run:read',            'run',          'read',           '查看执行历史'),
    ('run:terminate',       'run',          'terminate',      '终止执行');

-- ADMIN 角色拥有全部权限
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r, permission p WHERE r.name = 'ADMIN';

-- DEVELOPER 角色权限（管理自己的资源）
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r, permission p
WHERE r.name = 'DEVELOPER' AND p.code IN (
    'user:read', 'role:read', 'permission:read',
    'agent:create', 'agent:read', 'agent:update', 'agent:delete', 'agent:clone',
    'workflow:create', 'workflow:read', 'workflow:update', 'workflow:delete',
    'workflow:execute', 'workflow:clone', 'workflow:validate',
    'mcp_server:create', 'mcp_server:read', 'mcp_server:update', 'mcp_server:delete', 'mcp_server:test',
    'llm_provider:read', 'llm_provider:test',
    'run:read', 'run:terminate'
);

-- VIEWER 角色权限（只读）
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r, permission p
WHERE r.name = 'VIEWER' AND p.code IN (
    'user:read', 'role:read', 'permission:read',
    'agent:read', 'workflow:read', 'workflow:execute',
    'mcp_server:read', 'llm_provider:read',
    'run:read'
);

-- 默认 ADMIN 账户（密码：admin123）
-- BCrypt cost=12 哈希，首次启动后强制改密（status='PASSWORD_RESET'）
-- 此哈希由 BCryptPasswordEncoder(12).encode("admin123") 生成
INSERT INTO user_account (username, password_hash, display_name, status)
VALUES ('admin', '$2a$12$Dpu5.rQG1rKGsu3P6GzeqeJnSyuHTah0T/2Am69mOxq8UHrR2jbCC', 'Default Admin', 'PASSWORD_RESET');

INSERT INTO user_role (user_id, role_id)
SELECT u.id, r.id FROM user_account u, role r WHERE u.username = 'admin' AND r.name = 'ADMIN';
