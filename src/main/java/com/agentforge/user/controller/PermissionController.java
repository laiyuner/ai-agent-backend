package com.agentforge.user.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.user.entity.Permission;
import com.agentforge.user.mapper.PermissionMapper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 权限管理 API，对应 /api/v1/permissions 端点。
 *
 * <p>提供权限码列表查询能力，供前端角色管理页（分配权限时展示可选项）使用。
 * 需 {@code permission:read} 权限。
 *
 * <p>MVP 阶段仅支持查询内置的 28 个权限码，不支持权限的创建/修改/删除。
 */
@RestController
@RequestMapping("/api/v1/permissions")
public class PermissionController {

    private final PermissionMapper permissionMapper;

    /**
     * 构造器注入。
     *
     * @param permissionMapper 权限数据访问接口
     */
    public PermissionController(PermissionMapper permissionMapper) {
        this.permissionMapper = permissionMapper;
    }

    /**
     * 获取所有权限码列表，需要 permission:read 权限。
     *
     * @return 权限实体列表（含 code/resource/action/description 字段）
     */
    @GetMapping
    @PreAuthorize("@permissionChecker.check('permission:read')")
    public ApiResponse<List<Permission>> listPermissions() {
        return ApiResponse.success(permissionMapper.findAll());
    }
}
