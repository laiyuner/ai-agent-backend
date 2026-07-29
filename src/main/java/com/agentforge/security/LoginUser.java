package com.agentforge.security;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 登录用户上下文对象
 * <p>
 * 非数据库实体，仅在用户认证成功后用于在内存中携带登录态与授权信息，
 * 可在会话、线程局部或请求上下文中传递。实现 {@link Serializable} 以支持
 * 分布式会话缓存或序列化存储。
 * </p>
 */
@Data
@AllArgsConstructor
public class LoginUser implements Serializable {

    /** 用户 ID，对应 {@code UserAccount.id}，非空 */
    private Long userId;

    /** 用户名，对应 {@code UserAccount.username}，非空 */
    private String username;

    /** 邮箱地址，对应 {@code UserAccount.email}，可空 */
    private String email;

    /** 显示名称，对应 {@code UserAccount.displayName}，可空 */
    private String displayName;

    /** 当前用户拥有的角色名称列表，非空，元素为 {@code Role.name} */
    private List<String> roles;

    /** 当前用户拥有的权限码列表，非空，元素为 {@code Permission.code}；ADMIN 角色用户可空（拥有全部权限） */
    private List<String> permissions;

    /**
     * 判断当前用户是否拥有指定角色。
     *
     * @param roleName 角色名称，对应 {@code Role.name}
     * @return 当 roles 列表包含该角色时返回 true，roles 为 null 或不包含时返回 false
     */
    public boolean hasRole(String roleName) {
        return roles != null && roles.contains(roleName);
    }

    /**
     * 判断当前用户是否拥有指定权限码。
     * <p>
     * 特殊规则：当用户拥有 {@code ADMIN} 角色时直接返回 true，即管理员具备全部权限，
     * 此时不再校验 permissions 列表内容。
     * </p>
     *
     * @param permissionCode 权限码，对应 {@code Permission.code}
     * @return 当用户为 ADMIN 角色或 permissions 列表包含该权限码时返回 true，否则返回 false
     */
    public boolean hasPermission(String permissionCode) {
        if (hasRole("ADMIN")) {
            return true;
        }
        return permissions != null && permissions.contains(permissionCode);
    }
}
