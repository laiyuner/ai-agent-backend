package com.agentforge.user.dto;

import lombok.Data;

/**
 * 登出请求 DTO。
 *
 * <p>对应接口：{@code POST /api/v1/auth/logout}
 *
 * <p>{@code refreshToken} 字段可选——如果客户端同时提交 refresh token，
 * 服务端会将其加入黑名单，防止被盗的 refresh token 在有效期内换取新 access token。
 *
 * <p>access token 从 {@code Authorization} header 提取（Bearer token），
 * 不在此 DTO 中。
 */
@Data
public class LogoutRequest {

    /** 待撤销的 refresh token，可选；提交时服务端会将其加入黑名单 */
    private String refreshToken;
}
