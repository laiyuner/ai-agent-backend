-- 修复 user_account.status CHECK 约束：添加 DISABLED 状态
--
-- 背景：V1.0.0 的 CHECK 约束为 ('ACTIVE', 'INACTIVE', 'PASSWORD_RESET', 'LOCKED')，
-- 但 Java 代码（AuthService.login/refresh、UserController.updateStatus）使用 'DISABLED'
-- 表示禁用状态。这导致管理员调用 PUT /api/v1/users/{id}/status?status=DISABLED 时
-- 会触发 CheckConstraintViolationException，禁用功能完全不可用。
--
-- 修复策略：
--   1. 删除旧约束 user_account_status_check
--   2. 添加新约束，同时包含 INACTIVE（兼容历史数据）和 DISABLED（代码实际使用）
--   3. 保留 INACTIVE 是为了向前兼容——如果已有数据用了 INACTIVE，不会因迁移失败
--   4. 后续版本可通过数据迁移将 INACTIVE 统一为 DISABLED 后移除 INACTIVE
--
-- 注意：此迁移脚本幂等安全（DROP CONSTRAINT IF EXISTS + ADD CONSTRAINT）。

ALTER TABLE user_account DROP CONSTRAINT IF EXISTS user_account_status_check;

ALTER TABLE user_account ADD CONSTRAINT user_account_status_check
    CHECK (status IN ('ACTIVE', 'INACTIVE', 'DISABLED', 'PASSWORD_RESET', 'LOCKED'));

COMMENT ON COLUMN user_account.status IS '用户状态：ACTIVE/DISABLED/PASSWORD_RESET/LOCKED（INACTIVE 已废弃，仅为兼容保留）';
