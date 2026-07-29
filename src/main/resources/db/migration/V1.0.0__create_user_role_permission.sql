-- 用户表
CREATE TABLE user_account (
    id              BIGSERIAL    PRIMARY KEY,
    username        VARCHAR(50)  NOT NULL UNIQUE,
    password_hash   VARCHAR(100) NOT NULL,
    email           VARCHAR(100),
    display_name    VARCHAR(50),
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'INACTIVE', 'PASSWORD_RESET', 'LOCKED')),
    last_login_at   TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE user_account IS '用户账号表';
COMMENT ON COLUMN user_account.password_hash IS 'BCrypt 加密的密码哈希，cost=12';
COMMENT ON COLUMN user_account.status IS '用户状态：ACTIVE/INACTIVE/PASSWORD_RESET/LOCKED';

-- 角色表
CREATE TABLE role (
    id           BIGSERIAL    PRIMARY KEY,
    name         VARCHAR(50)  NOT NULL UNIQUE,
    description  VARCHAR(200),
    is_builtin   BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE role IS '角色表，内置 ADMIN/DEVELOPER/VIEWER 三种';

-- 权限表
CREATE TABLE permission (
    id           BIGSERIAL    PRIMARY KEY,
    code         VARCHAR(100) NOT NULL UNIQUE,
    resource     VARCHAR(50)  NOT NULL,
    action       VARCHAR(20)  NOT NULL,
    description  VARCHAR(200)
);

COMMENT ON TABLE permission IS '权限表，权限码格式 {resource}:{action}';

-- 用户-角色关联表
CREATE TABLE user_role (
    user_id  BIGINT NOT NULL REFERENCES user_account(id) ON DELETE CASCADE,
    role_id  BIGINT NOT NULL REFERENCES role(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, role_id)
);

-- 角色-权限关联表
CREATE TABLE role_permission (
    role_id       BIGINT NOT NULL REFERENCES role(id) ON DELETE CASCADE,
    permission_id BIGINT NOT NULL REFERENCES permission(id) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_id)
);

-- 索引
-- 注意：user_role(user_id) 和 role_permission(role_id) 已被复合主键覆盖，无需单独建索引
CREATE INDEX idx_user_account_status ON user_account(status);
CREATE INDEX idx_user_role_role ON user_role(role_id);
CREATE INDEX idx_role_permission_permission ON role_permission(permission_id);
CREATE INDEX idx_permission_resource ON permission(resource);

-- updated_at 自动更新触发器
CREATE OR REPLACE FUNCTION update_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_user_account_updated_at BEFORE UPDATE ON user_account
    FOR EACH ROW EXECUTE FUNCTION update_updated_at();
