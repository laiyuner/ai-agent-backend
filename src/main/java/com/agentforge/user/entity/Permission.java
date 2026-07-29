package com.agentforge.user.entity;

import lombok.Data;

/**
 * 权限实体
 * <p>
 * 对应数据库表 {@code permission}，定义系统中可被授予或拒绝的最细粒度操作单元。
 * 每条权限由 {@code resource}（资源）与 {@code action}（动作）组合而成，
 * 并通过 {@code code} 暴露统一的权限码供业务层校验使用。
 * 权限通过角色-权限关联表挂载到角色下。
 * </p>
 */
@Data
public class Permission {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** 权限码，对应数据库列 {@code code}，非空，唯一，格式通常为 {@code resource:action}，用于鉴权时引用 */
    private String code;

    /** 权限对应的资源标识，对应数据库列 {@code resource}，非空，如 {@code user}、{@code agent} */
    private String resource;

    /** 权限对应的动作，对应数据库列 {@code action}，非空，如 {@code read}、{@code write}、{@code delete} */
    private String action;

    /** 权限描述，对应数据库列 {@code description}，可空，用于说明权限用途 */
    private String description;
}
