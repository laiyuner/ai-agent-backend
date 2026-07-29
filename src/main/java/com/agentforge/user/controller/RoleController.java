package com.agentforge.user.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.user.entity.Permission;
import com.agentforge.user.entity.Role;
import com.agentforge.user.service.RoleService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色管理 API，对应 /api/v1/roles 端点。
 *
 * <p>提供角色列表查询和角色权限查询能力，供前端角色管理页使用。
 * 所有接口通过 {@link PreAuthorize} 注解校验 {@code role:read} 权限。
 *
 * <p>MVP 阶段仅支持查询内置的 3 种角色（ADMIN/DEVELOPER/VIEWER），
 * 不支持角色的创建/修改/删除。
 */
@RestController
@RequestMapping("/api/v1/roles")
public class RoleController {

    private final RoleService roleService;

    /**
     * 构造器注入。
     *
     * @param roleService 角色查询服务
     */
    public RoleController(RoleService roleService) {
        this.roleService = roleService;
    }

    /**
     * 获取所有角色列表，需要 role:read 权限。
     *
     * @return 角色实体列表
     */
    @GetMapping
    @PreAuthorize("@permissionChecker.check('role:read')")
    public ApiResponse<List<Role>> listRoles() {
        return ApiResponse.success(roleService.listRoles());
    }

    /**
     * 获取指定角色关联的权限列表，需要 role:read 权限。
     *
     * @param id 角色主键 ID
     * @return 该角色关联的权限列表
     */
    @GetMapping("/{id}/permissions")
    @PreAuthorize("@permissionChecker.check('role:read')")
    public ApiResponse<List<Permission>> listPermissionsByRole(@PathVariable Long id) {
        return ApiResponse.success(roleService.listPermissionsByRoleId(id));
    }
}
