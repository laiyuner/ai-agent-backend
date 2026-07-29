package com.agentforge.user.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录请求 DTO。
 *
 * <p>对应接口：{@code POST /api/v1/auth/login}
 *
 * <p>客户端提交用户名和密码，服务端校验通过后返回
 * {@link LoginResponse}（含 access/refresh token 及用户信息）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoginRequest {

    /** 用户名，必填，不能为空白字符串 */
    @NotBlank(message = "用户名不能为空")
    private String username;

    /** 密码明文，必填，不能为空白字符串（传输层应通过 HTTPS 保护） */
    @NotBlank(message = "密码不能为空")
    private String password;
}
