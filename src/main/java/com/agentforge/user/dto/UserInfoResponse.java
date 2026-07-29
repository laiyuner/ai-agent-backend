package com.agentforge.user.dto;

import com.agentforge.user.entity.UserAccount;
import lombok.Data;

import java.util.List;

/**
 * 用户信息响应 DTO。
 *
 * <p>用于返回用户的基本信息及角色名称列表，常见于登录响应、
 * 用户详情查询、当前用户信息查询等场景。
 */
@Data
public class UserInfoResponse {

    /** 用户唯一标识 */
    private Long id;

    /** 登录用户名（系统内唯一） */
    private String username;

    /** 邮箱地址 */
    private String email;

    /** 显示名称（昵称） */
    private String displayName;

    /** 账号状态（如 ACTIVE / DISABLED 等） */
    private String status;

    /** 用户被授予的角色名称列表 */
    private List<String> roles;

    /**
     * 静态工厂方法，将 {@link UserAccount} 实体转换为响应 DTO。
     *
     * <p>会提取实体上的基本字段，并把关联的角色集合映射为角色名称列表。
     *
     * @param user 用户实体对象
     * @return 填充好的用户信息响应对象
     */
    public static UserInfoResponse from(UserAccount user) {
        UserInfoResponse response = new UserInfoResponse();
        response.id = user.getId();
        response.username = user.getUsername();
        response.email = user.getEmail();
        response.displayName = user.getDisplayName();
        response.status = user.getStatus();
        if (user.getRoles() != null) {
            response.roles = user.getRoles().stream()
                    .map(r -> r.getName())
                    .toList();
        }
        return response;
    }
}
