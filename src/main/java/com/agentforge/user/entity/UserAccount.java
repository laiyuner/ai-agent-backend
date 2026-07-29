package com.agentforge.user.entity;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 用户账户实体
 * <p>
 * 对应数据库表 {@code user_account}，记录用户登录凭证、基本资料与账号状态。
 * 通过 {@link #roles} 与 {@link #permissions} 两个非数据库字段携带授权信息，
 * 用于在业务层与安全层之间传递当前用户的角色和权限码集合。
 * </p>
 */
@Data
public class UserAccount {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** 登录用户名，对应数据库列 {@code username}，非空，全局唯一 */
    private String username;

    /** 密码哈希值，对应数据库列 {@code password_hash}，非空，存储加密后的密码 */
    private String passwordHash;

    /** 邮箱地址，对应数据库列 {@code email}，可空，用于通知与找回密码 */
    private String email;

    /** 显示名称，对应数据库列 {@code display_name}，可空，用于界面展示 */
    private String displayName;

    /**
     * 账号状态，对应数据库列 {@code status}，非空。
     * 取值范围：{@code ACTIVE}（正常）、{@code PASSWORD_RESET}（需重置密码）、
     * {@code DISABLED}（禁用）等。
     */
    private String status;

    /** 最近一次登录时间，对应数据库列 {@code last_login_at}，可空，未登录过时为 null */
    private OffsetDateTime lastLoginAt;

    /** 创建时间，对应数据库列 {@code created_at}，非空，由数据库默认值填充 */
    private OffsetDateTime createdAt;

    /** 更新时间，对应数据库列 {@code updated_at}，非空，每次更新自动刷新 */
    private OffsetDateTime updatedAt;

    /** 关联的角色列表（非数据库字段，查询时填充） */
    private List<Role> roles;

    /** 关联的权限码列表（非数据库字段，查询时填充） */
    private List<String> permissions;

    /**
     * 判断当前账号是否处于正常可用状态。
     *
     * @return 当 status 等于 {@code ACTIVE} 时返回 true，否则返回 false
     */
    public boolean isActive() {
        return "ACTIVE".equals(status);
    }

    /**
     * 判断当前账号是否必须重置密码后才能继续使用。
     *
     * @return 当 status 等于 {@code PASSWORD_RESET} 时返回 true，否则返回 false
     */
    public boolean mustResetPassword() {
        return "PASSWORD_RESET".equals(status);
    }
}
