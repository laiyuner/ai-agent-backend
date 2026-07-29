package com.agentforge.user.dto;

import lombok.Data;

import java.util.List;

/**
 * 登录响应 DTO。
 *
 * <p>对应接口：{@code POST /api/v1/auth/login} 的成功响应体。
 *
 * <p>包含访问令牌（access token）、刷新令牌（refresh token）、
 * 令牌过期秒数、是否需要强制重置密码标志，以及用户基本信息与权限列表。
 */
@Data
public class LoginResponse {

    /** 访问令牌（JWT），用于后续受保护接口的 Bearer 认证 */
    private String accessToken;

    /** 刷新令牌，用于在 access token 过期后换取新的 access token */
    private String refreshToken;

    /** access token 的有效时长，单位：秒 */
    private long expiresIn;

    /** 是否必须重置密码（如管理员重置后首次登录场景），为 true 时前端应跳转改密页 */
    private boolean mustResetPassword;

    /** 当前登录用户的基本信息 */
    private UserInfoResponse userInfo;

    /** 当前用户被授予的权限标识列表（如 "user:read"、"user:write"） */
    private List<String> permissions;

    /**
     * 静态工厂方法，按字段顺序组装一个 {@link LoginResponse} 实例。
     *
     * @param accessToken       访问令牌
     * @param refreshToken      刷新令牌
     * @param expiresIn         access token 有效期（秒）
     * @param mustResetPassword 是否必须重置密码
     * @param userInfo          用户基本信息
     * @param permissions       权限标识列表
     * @return 已填充字段的登录响应对象
     */
    public static LoginResponse of(String accessToken, String refreshToken, long expiresIn,
                                    boolean mustResetPassword, UserInfoResponse userInfo,
                                    List<String> permissions) {
        LoginResponse response = new LoginResponse();
        response.accessToken = accessToken;
        response.refreshToken = refreshToken;
        response.expiresIn = expiresIn;
        response.mustResetPassword = mustResetPassword;
        response.userInfo = userInfo;
        response.permissions = permissions;
        return response;
    }
}
