package com.agentforge.user.mapper;

import com.agentforge.user.entity.Permission;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 权限数据访问接口，对应 permission 表和 role_permission 关联表。
 *
 * <p>提供权限记录的查询，以及基于角色集合或用户 ID 查询权限码列表的能力，
 * 用于登录后构建用户的权限码集合。
 */
public interface PermissionMapper {

    /**
     * 根据权限 ID 查询权限记录。
     *
     * @param id 权限主键 ID
     * @return 权限实体；不存在时返回 null
     */
    Permission findById(@Param("id") Long id);

    /**
     * 根据权限码查询权限记录，用于权限码唯一性校验。
     *
     * @param code 权限码（如 user:read）
     * @return 权限实体；不存在时返回 null
     */
    Permission findByCode(@Param("code") String code);

    /**
     * 查询全部权限记录，用于权限列表展示。
     *
     * @return 权限实体列表
     */
    List<Permission> findAll();

    /**
     * 根据角色 ID 集合查询这些角色关联的所有权限，用于通过角色聚合权限。
     *
     * @param roleIds 角色 ID 列表
     * @return 权限实体列表
     */
    List<Permission> findByRoleIds(@Param("roleIds") List<Long> roleIds);

    /**
     * 根据用户 ID 查询其拥有的所有权限码，经过 user→role→permission 三表关联。
     *
     * @param userId 用户主键 ID
     * @return 权限码字符串列表（如 user:read、user:create）
     */
    List<String> findPermissionCodesByUserId(@Param("userId") Long userId);
}
