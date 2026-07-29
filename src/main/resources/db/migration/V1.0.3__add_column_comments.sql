-- 补充所有表的字段注释
--
-- 背景：V1.0.0 创建表时只对部分字段（password_hash, status）添加了 COMMENT，
-- 其余字段缺少注释。此迁移为所有表的全部字段补充 COMMENT ON COLUMN，
-- 便于 DBA 和开发者通过 \d+ 或 information_schema 查看字段含义。
--
-- 注意：COMMENT 是幂等的，重复执行只会覆盖现有注释，不会报错。

-- ============ user_account ============
COMMENT ON COLUMN user_account.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN user_account.username IS '登录用户名，全局唯一，3-50 字符';
COMMENT ON COLUMN user_account.password_hash IS 'BCrypt 加密的密码哈希，cost=12，不可逆';
COMMENT ON COLUMN user_account.email IS '邮箱地址，可用于通知和密码找回（MVP 暂不验证格式）';
COMMENT ON COLUMN user_account.display_name IS '显示名称，用于界面展示，可为空';
COMMENT ON COLUMN user_account.status IS '用户状态：ACTIVE/DISABLED/PASSWORD_RESET/LOCKED（INACTIVE 已废弃，仅为兼容保留）';
COMMENT ON COLUMN user_account.last_login_at IS '最近一次登录成功时间（UTC，带时区），用于审计';
COMMENT ON COLUMN user_account.created_at IS '记录创建时间（UTC，带时区），由数据库 DEFAULT CURRENT_TIMESTAMP 填充';
COMMENT ON COLUMN user_account.updated_at IS '记录最后更新时间（UTC，带时区），由触发器 trg_user_account_updated_at 自动维护';

-- ============ role ============
COMMENT ON COLUMN role.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN role.name IS '角色名称，全局唯一，如 ADMIN/DEVELOPER/VIEWER';
COMMENT ON COLUMN role.description IS '角色描述，用于管理界面展示';
COMMENT ON COLUMN role.is_builtin IS '是否为内置角色（TRUE=内置不可删除，FALSE=用户自定义）';
COMMENT ON COLUMN role.created_at IS '记录创建时间（UTC，带时区）';

-- ============ permission ============
COMMENT ON COLUMN permission.id IS '主键，自增 BIGINT';
COMMENT ON COLUMN permission.code IS '权限码，全局唯一，格式 {resource}:{action}，如 user:read';
COMMENT ON COLUMN permission.resource IS '资源类型，如 user/role/agent/workflow/mcp_server/llm_provider/run';
COMMENT ON COLUMN permission.action IS '操作类型，如 create/read/update/delete/execute/clone/assign_role';
COMMENT ON COLUMN permission.description IS '权限描述，用于管理界面展示';

-- ============ user_role ============
COMMENT ON COLUMN user_role.user_id IS '用户 ID，外键引用 user_account.id，删除时级联';
COMMENT ON COLUMN user_role.role_id IS '角色 ID，外键引用 role.id，删除时级联';

-- ============ role_permission ============
COMMENT ON COLUMN role_permission.role_id IS '角色 ID，外键引用 role.id，删除时级联';
COMMENT ON COLUMN role_permission.permission_id IS '权限 ID，外键引用 permission.id，删除时级联';
