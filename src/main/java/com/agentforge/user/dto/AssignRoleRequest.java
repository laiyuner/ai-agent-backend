package com.agentforge.user.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 分配角色请求 DTO。
 *
 * <p>对应接口：{@code POST /api/v1/users/{id}/roles}
 *
 * <p>将指定角色分配给目标用户。路径中的 {@code {id}} 为目标用户 ID，
 * 请求体中的 {@code roleId} 为待分配的角色 ID。
 */
@Data
public class AssignRoleRequest {

    /** 待分配的角色 ID，必填，不能为 null */
    @NotNull(message = "roleId 不能为空")
    private Long roleId;
}
