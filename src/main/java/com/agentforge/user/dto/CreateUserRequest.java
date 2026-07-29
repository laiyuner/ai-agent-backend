package com.agentforge.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建用户请求 DTO。
 *
 * <p>对应接口：{@code POST /api/v1/users}
 *
 * <p>由管理员调用以创建新用户。用户名与密码为必填项且需满足长度约束，
 * 邮箱与显示名称为可选项。
 */
@Data
public class CreateUserRequest {

    /** 用户名，必填，长度 3-50 */
    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 50, message = "用户名长度必须在 3-50 之间")
    private String username;

    /** 密码明文，必填，长度 8-50（传输层应通过 HTTPS 保护） */
    @NotBlank(message = "密码不能为空")
    @Size(min = 8, max = 50, message = "密码长度必须在 8-50 之间")
    private String password;

    /** 邮箱地址，可选 */
    private String email;

    /** 显示名称（昵称），可选 */
    private String displayName;
}
