package com.agentforge.user.dto;

import lombok.Data;

/**
 * 更新个人信息请求 DTO。
 *
 * <p>对应接口：{@code PUT /api/v1/auth/me}
 *
 * <p>支持修改显示名称、邮箱；当需要修改密码时，
 * 必须同时提交 {@code oldPassword} 和 {@code newPassword}。
 * 新密码需满足复杂度要求：至少 8 位且同时包含字母和数字。
 */
@Data
public class UpdateProfileRequest {

    /** 显示名称，可选；为 null 时表示不更新该字段 */
    private String displayName;

    /** 邮箱地址，可选；为 null 时表示不更新该字段 */
    private String email;

    /**
     * 旧密码，仅在修改密码时必填。
     *
     * <p>服务端会用此值与当前密码比对以确认操作者身份。
     * 当 {@code newPassword} 不为空时此字段必填。
     */
    private String oldPassword;

    /**
     * 新密码，仅在修改密码时必填。
     *
     * <p>校验规则：至少 8 位，且同时包含字母和数字。
     * 当此字段非空时 {@code oldPassword} 也必须提交。
     */
    private String newPassword;
}
