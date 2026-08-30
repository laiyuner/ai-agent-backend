package com.agentforge.user.dto;

import com.agentforge.user.entity.UserAccount;
import lombok.Data;

import java.util.List;

/**
 * 用户信息响应 DTO。
 *
 * <p>用于返回用户的基本信息及角色名称列表，常见于登录响应、
 * 用户详情查询、当前用户信息查询等场景。
 */
@Data
public class UserInfoResponse {

    /** 用户唯一标识 */
    private Long id;

    /** 登录用户名（系统内唯一） */
    private String username;

    /** 邮箱地址 */
    private String email;

    /** 显示名称（昵称） */
    private String displayName;

    /** 账号状态（如 ACTIVE / DISABLED 等） */
    private String status;

    /**
     * 是否必须重置密码（账号状态为 PASSWORD_RESET 时为 true）。
     *
     * <p>与 {@code LoginResponse.mustResetPassword} 语义一致：前端在页面刷新后
     * 通过 {@code GET /api/v1/auth/me} 恢复会话时，据此判断是否需要重新弹出
     * 强制改密弹窗，防止用户通过刷新页面绕过首次登录强制改密。
     */
    private boolean mustResetPassword;

    /** 用户被授予的角色名称列表 */
    private List<String> roles;

    /**
     * 当前用户被授予的权限标识列表（如 "agent:read"、"workflow:execute"）。
     *
     * <p>与 {@code LoginResponse.permissions} 语义一致：前端以该列表作为
     * 导航菜单、路由守卫、按钮级显隐的唯一权限事实来源（single source of truth）。
     * 登录响应与 /auth/me 均返回此字段，保证页面刷新（会话恢复）后
     * 前端权限状态不丢失。
     */
    private List<String> permissions;

    /**
     * 静态工厂方法，将 {@link UserAccount} 实体转换为响应 DTO。
     *
     * <p>会提取实体上的基本字段，并把关联的角色集合映射为角色名称列表。
     *
     * @param user 用户实体对象
     * @return 填充好的用户信息响应对象
     */
    public static UserInfoResponse from(UserAccount user) {
        UserInfoResponse response = new UserInfoResponse();
        response.id = user.getId();
        response.username = user.getUsername();
        response.email = user.getEmail();
        response.displayName = user.getDisplayName();
        response.status = user.getStatus();
        // 与 LoginResponse.mustResetPassword 同源：状态为 PASSWORD_RESET 时前端需强制改密
        response.mustResetPassword = "PASSWORD_RESET".equals(user.getStatus());
        if (user.getRoles() != null) {
            response.roles = user.getRoles().stream()
                    .map(r -> r.getName())
                    .toList();
        }
        return response;
    }
}
