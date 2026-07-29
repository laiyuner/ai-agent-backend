package com.agentforge.user.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 刷新 token 请求 DTO。
 *
 * <p>对应接口：{@code POST /api/v1/auth/refresh}
 *
 * <p>客户端在 access token 过期后，使用 refresh token 换取新的 access token。
 */
@Data
public class RefreshTokenRequest {

    /** 刷新令牌，必填，不能为空白字符串；服务端校验其有效性与黑名单状态 */
    @NotBlank(message = "refresh_token 不能为空")
    private String refreshToken;
}
