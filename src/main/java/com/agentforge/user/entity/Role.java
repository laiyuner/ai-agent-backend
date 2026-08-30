package com.agentforge.user.entity;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 角色实体
 * <p>
 * 对应数据库表 {@code role}，描述系统中可分配给用户的角色。
 * 角色分为内置角色（如 ADMIN）与自定义角色，通过用户-角色关联表与用户绑定，
 * 一个用户可拥有多个角色，每个角色可关联多个权限。
 * </p>
 */
@Data
public class Role {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** 角色名称，对应数据库列 {@code name}，非空，唯一，如 {@code ADMIN}、{@code USER} */
    private String name;

    /** 角色描述，对应数据库列 {@code description}，可空，用于说明角色职责 */
    private String description;

    /**
     * 是否为系统内置角色，对应数据库列 {@code is_builtin}，非空。
     * 内置角色不可删除或重命名；{@code true} 表示内置，{@code false} 表示用户自定义。
     */
    private Boolean isBuiltin;

    /** 创建时间，对应数据库列 {@code created_at}，非空，由数据库默认值填充 */
    private OffsetDateTime createdAt;

    /**
     * 该角色当前分配的用户数量（非持久化字段）。
     *
     * <p>仅由 {@code RoleMapper.findAllWithUserCount()} 聚合查询填充，
     * 用于前端角色管理页展示"几名成员在使用"；普通单表查询时为 null。
     */
    private Long userCount;
}
