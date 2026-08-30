package com.agentforge.user.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.user.entity.Permission;
import com.agentforge.user.entity.Role;
import com.agentforge.user.mapper.PermissionMapper;
import com.agentforge.user.mapper.RoleMapper;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 角色查询服务，提供角色列表查询和角色权限查询能力。
 *
 * <p>聚合 {@link RoleMapper} 和 {@link PermissionMapper} 两个数据访问接口，
 * 为前端角色管理页提供数据支撑。
 *
 * <p>本服务仅提供只读查询能力（设计文档 7.1.8），角色的创建/修改/删除
 * 在 MVP 阶段不支持（内置 3 种角色已满足需求）。
 */
@Service
public class RoleService {

    private final RoleMapper roleMapper;
    private final PermissionMapper permissionMapper;

    /**
     * 构造器注入。
     *
     * @param roleMapper       角色数据访问接口
     * @param permissionMapper 权限数据访问接口
     */
    public RoleService(RoleMapper roleMapper, PermissionMapper permissionMapper) {
        this.roleMapper = roleMapper;
        this.permissionMapper = permissionMapper;
    }

    /**
     * 查询全部角色（含每个角色已分配的用户数量），用于前端角色列表展示。
     *
     * @return 角色实体列表（按创建时间排序，userCount 为分配用户数）
     */
    public List<Role> listRoles() {
        return roleMapper.findAllWithUserCount();
    }

    /**
     * 查询指定角色关联的权限列表，用于前端查看角色的权限详情。
     *
     * @param roleId 角色 ID
     * @return 该角色关联的权限列表
     * @throws BusinessException 当角色不存在时抛出 {@link ErrorCode#ROLE_NOT_FOUND}
     */
    public List<Permission> listPermissionsByRoleId(Long roleId) {
        if (roleMapper.findById(roleId) == null) {
            throw new BusinessException(ErrorCode.ROLE_NOT_FOUND);
        }
        return permissionMapper.findByRoleIds(Collections.singletonList(roleId));
    }
}
