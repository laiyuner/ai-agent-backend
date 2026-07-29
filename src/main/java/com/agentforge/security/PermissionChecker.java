package com.agentforge.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * 权限检查器，供 {@code @PreAuthorize("@permissionChecker.check('xxx')}") } 调用，
 * 也可在业务代码中手动调用以执行权限校验。
 *
 * <p>提供三类校验能力：
 * <ul>
 *   <li>权限码校验（{@link #check} / {@link #requirePermission}）：基于权限码字符串</li>
 *   <li>资源所有权校验（{@link #checkOwnership}）：基于资源所有者 ID</li>
 *   <li>当前用户信息查询（{@link #isAdmin} / {@link #getCurrentUserId}）</li>
 * </ul>
 *
 * <p>ADMIN 角色在任何校验中均自动通过，享有超级权限。
 * 当前登录用户通过 {@link SecurityUtils} 从 {@link org.springframework.security.core.context.SecurityContext} 获取。
 */
@Component
public class PermissionChecker {

    /**
     * 校验当前用户是否拥有指定权限码。
     * ADMIN 角色自动通过所有校验。
     *
     * @param permissionCode 权限码（如 user:read、user:create）
     * @return 有权限返回 true；未登录或无权限返回 false
     */
    public boolean check(String permissionCode) {
        LoginUser currentUser = SecurityUtils.getCurrentUser();
        if (currentUser == null) {
            return false;
        }
        return currentUser.hasPermission(permissionCode);
    }

    /**
     * 校验当前用户是否拥有指定权限码，无权限则抛异常。
     *
     * @param permissionCode 权限码
     * @throws AccessDeniedException 当无权限时抛出
     */
    public void requirePermission(String permissionCode) {
        if (!check(permissionCode)) {
            throw new AccessDeniedException("无权限：" + permissionCode);
        }
    }

    /**
     * 校验当前用户是否拥有指定资源的所有权。
     * ADMIN 角色跳过所有权校验。
     *
     * @param resourceOwnerId 资源所有者的用户 ID
     * @throws AccessDeniedException 当资源不属于当前用户且非 ADMIN 时抛出
     */
    public void checkOwnership(Long resourceOwnerId) {
        LoginUser currentUser = SecurityUtils.requireCurrentUser();
        if (currentUser.hasRole("ADMIN")) {
            return;
        }
        if (resourceOwnerId == null || !resourceOwnerId.equals(currentUser.getUserId())) {
            throw new AccessDeniedException("无权访问该资源");
        }
    }

    /**
     * 判断当前登录用户是否为 ADMIN 角色。
     *
     * @return 是 ADMIN 返回 true；未登录或非 ADMIN 返回 false
     */
    public boolean isAdmin() {
        return SecurityUtils.isAdmin();
    }

    /**
     * 获取当前登录用户的 ID，未登录时抛出异常。
     *
     * @return 当前用户 ID
     * @throws com.agentforge.common.BusinessException 当未登录时抛出 {@link com.agentforge.common.ErrorCode#UNAUTHORIZED}
     */
    public Long getCurrentUserId() {
        return SecurityUtils.requireCurrentUser().getUserId();
    }
}
