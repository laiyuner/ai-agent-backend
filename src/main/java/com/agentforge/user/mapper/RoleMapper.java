package com.agentforge.user.mapper;

import com.agentforge.user.entity.Role;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 角色数据访问接口，对应 role 表和 user_role 关联表。
 *
 * <p>提供角色记录的查询、新增，以及用户-角色关联关系的维护（分配、撤销、清空）。
 */
public interface RoleMapper {

    /**
     * 根据角色 ID 查询角色记录。
     *
     * @param id 角色主键 ID
     * @return 角色实体；不存在时返回 null
     */
    Role findById(@Param("id") Long id);

    /**
     * 根据角色名查询角色记录，用于角色唯一性校验。
     *
     * @param name 角色名
     * @return 角色实体；不存在时返回 null
     */
    Role findByName(@Param("name") String name);

    /**
     * 查询全部角色，用于角色列表展示。
     *
     * @return 角色实体列表
     */
    List<Role> findAll();

    /**
     * 查询全部角色并聚合每个角色已分配的用户数量（LEFT JOIN user_role 计数）。
     *
     * <p>用于前端角色管理页展示"几名成员在使用"；userCount 为非持久化字段，
     * 未分配用户的角色计数为 0（LEFT JOIN 保证角色不丢失）。
     *
     * @return 角色实体列表（含 userCount）
     */
    List<Role> findAllWithUserCount();

    /**
     * 查询指定用户关联的所有角色，用于登录后构建用户权限上下文。
     *
     * @param userId 用户主键 ID
     * @return 该用户拥有的角色列表
     */
    List<Role> findByUserId(@Param("userId") Long userId);

    /**
     * 新增角色记录，写入后主键回填到入参对象。
     *
     * @param role 角色实体
     * @return 受影响行数（成功为 1）
     */
    int insert(Role role);

    /**
     * 向 user_role 关联表插入一条记录，为用户分配角色。
     *
     * @param userId 用户主键 ID
     * @param roleId 角色主键 ID
     * @return 受影响行数（成功为 1）
     */
    int insertUserRole(@Param("userId") Long userId, @Param("roleId") Long roleId);

    /**
     * 删除 user_role 关联表中指定的用户-角色记录，撤销用户的某个角色。
     *
     * @param userId 用户主键 ID
     * @param roleId 角色主键 ID
     * @return 受影响行数（成功为 1）
     */
    int deleteUserRole(@Param("userId") Long userId, @Param("roleId") Long roleId);

    /**
     * 删除指定用户的所有角色关联记录，用于用户删除前的清理或角色重置。
     *
     * @param userId 用户主键 ID
     * @return 受影响行数
     */
    int deleteAllUserRoles(@Param("userId") Long userId);
}
