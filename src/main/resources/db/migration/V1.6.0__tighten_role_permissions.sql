-- ============================================================================
-- V1.6.0 收紧内置角色权限边界（RBAC 权限矩阵落地）
--
-- 背景：V1.0.1 初始化时 DEVELOPER/VIEWER 均被授予 user:read、role:read、
-- permission:read，意味着普通开发者/访客登录后可以拉取全部用户列表和角色
-- 权限配置（含用户名、邮箱等敏感信息），与"平台管理仅限管理员"的实际
-- 企业边界不符。同时 VIEWER 被授予 workflow:execute，访客可触发工作流
-- 运行造成 LLM token 消耗，与"只读审计"定位矛盾。
--
-- 收紧策略：
--   1. DEVELOPER 移除：user:read、role:read、permission:read
--      （开发者专注资源编排，平台账号治理交给 ADMIN）
--   2. VIEWER 移除：user:read、role:read、permission:read、workflow:execute
--      （访客严格只读：可查看工作流/Agent/MCP/LLM/运行历史，不可执行）
--
-- 收紧后的权限矩阵：
--   ADMIN     全部 30 项权限
--   DEVELOPER agent/workflow/mcp_server/llm_provider/run 的读写执行
--             + 各资源 test/clone/validate/terminate 细分权限（限自己的资源）
--   VIEWER    agent/workflow/mcp_server/llm_provider/run 的只读权限
--
-- 前端配合改造：导航菜单、路由守卫、按钮显隐改为以后端返回的
-- permissions 权限码列表驱动（/auth/login 与 /auth/me 均已返回），
-- 角色名仅用于展示，不再参与权限判断。
--
-- 幂等性说明：DELETE ... WHERE 重复执行无副作用，安全。
-- ============================================================================

-- 1. DEVELOPER 移除平台账号治理类权限
DELETE FROM role_permission
WHERE role_id = (SELECT id FROM role WHERE name = 'DEVELOPER')
  AND permission_id IN (
      SELECT id FROM permission WHERE code IN (
          'user:read', 'role:read', 'permission:read'
      )
  );

-- 2. VIEWER 移除平台账号治理类权限与工作流执行权限
DELETE FROM role_permission
WHERE role_id = (SELECT id FROM role WHERE name = 'VIEWER')
  AND permission_id IN (
      SELECT id FROM permission WHERE code IN (
          'user:read', 'role:read', 'permission:read', 'workflow:execute'
      )
  );
