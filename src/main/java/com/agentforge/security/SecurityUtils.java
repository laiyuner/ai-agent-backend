package com.agentforge.security;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 安全工具类，从 {@link SecurityContextHolder} 获取当前登录用户信息。
 *
 * <p>所有方法均为静态方法，类不可实例化。
 * 当前登录用户以 {@link LoginUser} 形式存储在 SecurityContext 的 Authentication.principal 中。
 *
 * <p>提供两类方法：
 * <ul>
 *   <li>软查询（返回 null 表示未登录）：{@link #getCurrentUser}、{@link #getCurrentUserId}、{@link #isAdmin}</li>
 *   <li>硬要求（未登录抛出 {@link BusinessException}）：{@link #requireCurrentUser}</li>
 * </ul>
 */
public final class SecurityUtils {

    /**
     * 私有构造器，禁止实例化工具类。
     */
    private SecurityUtils() {}

    /**
     * 获取当前登录用户，未登录或 principal 类型不匹配时返回 null。
     *
     * @return 当前登录用户；未登录时返回 null
     */
    public static LoginUser getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof LoginUser) {
            return (LoginUser) principal;
        }
        return null;
    }

    /**
     * 获取当前登录用户，未登录时抛出 {@link BusinessException}。
     *
     * @return 当前登录用户
     * @throws BusinessException 当未登录时抛出 {@link ErrorCode#UNAUTHORIZED}
     */
    public static LoginUser requireCurrentUser() {
        LoginUser user = getCurrentUser();
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return user;
    }

    /**
     * 获取当前登录用户的 ID，未登录时返回 null。
     *
     * @return 当前用户 ID；未登录时返回 null
     */
    public static Long getCurrentUserId() {
        LoginUser user = getCurrentUser();
        return user != null ? user.getUserId() : null;
    }

    /**
     * 判断当前登录用户是否拥有 ADMIN 角色。
     *
     * @return 是 ADMIN 返回 true；未登录或非 ADMIN 返回 false
     */
    public static boolean isAdmin() {
        LoginUser user = getCurrentUser();
        return user != null && user.hasRole("ADMIN");
    }
}
