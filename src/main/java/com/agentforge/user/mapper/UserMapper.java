package com.agentforge.user.mapper;

import com.agentforge.user.entity.UserAccount;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 用户数据访问接口，对应 user_account 表。
 *
 * <p>提供用户记录的增删改查、分页查询、登录时间更新、密码更新和状态更新等基础操作。
 * 所有方法均使用 {@link Param} 注解绑定 SQL 参数。
 */
public interface UserMapper {

    /**
     * 根据用户 ID 查询用户记录。
     *
     * @param id 用户主键 ID
     * @return 用户实体；不存在时返回 null
     */
    UserAccount findById(@Param("id") Long id);

    /**
     * 根据用户名查询用户记录，用于登录认证和唯一性校验。
     *
     * @param username 用户名
     * @return 用户实体；不存在时返回 null
     */
    UserAccount findByUsername(@Param("username") String username);

    /**
     * 分页查询用户列表，支持按关键词过滤。
     *
     * @param offset 起始行偏移量（从 0 开始）
     * @param size 每页记录数
     * @param keyword 过滤关键词（可为 null，表示不过滤）
     * @return 当前页的用户实体列表
     */
    List<UserAccount> findByPage(@Param("offset") int offset,
                                 @Param("size") int size,
                                 @Param("keyword") String keyword);

    /**
     * 统计满足关键词条件的用户总数，用于分页计算总页数。
     *
     * @param keyword 过滤关键词（可为 null，表示统计全部）
     * @return 用户记录总数
     */
    long count(@Param("keyword") String keyword);

    /**
     * 插入一条用户记录，写入后主键回填到入参对象。
     *
     * @param user 用户实体
     * @return 受影响行数（成功为 1）
     */
    int insert(UserAccount user);

    /**
     * 根据主键更新用户记录的可变字段。
     *
     * @param user 用户实体（需携带主键和待更新字段）
     * @return 受影响行数（成功为 1）
     */
    int update(UserAccount user);

    /**
     * 更新指定用户的最后登录时间，用于登录审计。
     *
     * @param id 用户主键 ID
     * @param lastLoginAt 最后登录时间
     * @return 受影响行数（成功为 1）
     */
    int updateLastLoginAt(@Param("id") Long id, @Param("lastLoginAt") OffsetDateTime lastLoginAt);

    /**
     * 更新用户密码哈希和状态，用于密码重置场景。
     *
     * @param id 用户主键 ID
     * @param passwordHash 新密码哈希值
     * @param status 用户状态（如 ACTIVE、PASSWORD_RESET）
     * @return 受影响行数（成功为 1）
     */
    int updatePassword(@Param("id") Long id, @Param("passwordHash") String passwordHash, @Param("status") String status);

    /**
     * 更新用户状态，用于启用/禁用/锁定用户。
     *
     * @param id 用户主键 ID
     * @param status 用户状态（如 ACTIVE、DISABLED、LOCKED）
     * @return 受影响行数（成功为 1）
     */
    int updateStatus(@Param("id") Long id, @Param("status") String status);

    /**
     * 根据主键物理删除用户记录。
     *
     * <p>注意：调用前应先通过 {@link RoleMapper#deleteAllUserRoles} 清除用户-角色关联，
     * 避免外键约束冲突（user_role.user_id 外键引用 user_account.id）。
     * 用户创建的 workflow/agent/mcp_server 等资源不级联删除，owner_id 会变成悬空引用，
     * 前端列表查询时通过 LEFT JOIN 显示"已删除用户"。
     *
     * @param id 用户主键 ID
     * @return 受影响行数（成功为 1；用户不存在返回 0）
     */
    int deleteById(@Param("id") Long id);
}
