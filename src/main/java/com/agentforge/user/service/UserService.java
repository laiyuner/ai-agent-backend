package com.agentforge.user.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.common.PageResult;
import com.agentforge.user.entity.UserAccount;
import com.agentforge.user.mapper.PermissionMapper;
import com.agentforge.user.mapper.RoleMapper;
import com.agentforge.user.mapper.UserMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 用户管理服务，提供用户 CRUD、角色分配、状态更新、密码重置等业务能力。
 *
 * <p>聚合 {@link UserMapper}、{@link RoleMapper}、{@link PermissionMapper} 三个数据访问接口，
 * 完成用户与其角色、权限的关联组装，以及对用户记录的写操作。
 *
 * <p>写操作方法使用 {@link Transactional} 注解保证事务一致性，
 * 业务校验失败时统一抛出 {@link BusinessException}。
 *
 * <p>密码相关操作通过 {@link PasswordEncoder} 进行 BCrypt 哈希处理，
 * 密码强度校验规则：至少 8 位且同时包含字母和数字。
 */
@Service
public class UserService {

    private final UserMapper userMapper;
    private final RoleMapper roleMapper;
    private final PermissionMapper permissionMapper;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserMapper userMapper, RoleMapper roleMapper,
                       PermissionMapper permissionMapper, PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.permissionMapper = permissionMapper;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * 加载用户并组装其角色和权限码集合，用于登录后构建安全上下文。
     *
     * @param userId 用户主键 ID
     * @return 携带角色和权限码的用户实体
     * @throws BusinessException 当用户不存在时抛出 {@link ErrorCode#USER_NOT_FOUND}
     */
    public UserAccount loadUserWithPermissions(Long userId) {
        UserAccount user = userMapper.findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        user.setRoles(roleMapper.findByUserId(userId));
        user.setPermissions(permissionMapper.findPermissionCodesByUserId(userId));
        return user;
    }

    /**
     * 根据用户名查询用户，用于登录认证流程。
     *
     * @param username 用户名
     * @return 用户实体；不存在时返回 null
     */
    public UserAccount findByUsername(String username) {
        return userMapper.findByUsername(username);
    }

    /**
     * 分页查询用户列表。
     *
     * @param page 页码（从 1 开始）
     * @param size 每页记录数
     * @param keyword 过滤关键词（可为 null）
     * @return 分页结果，包含当前页记录和总数
     */
    public PageResult<UserAccount> listUsers(int page, int size, String keyword) {
        int offset = (page - 1) * size;
        List<UserAccount> users = userMapper.findByPage(offset, size, keyword);
        long total = userMapper.count(keyword);
        return PageResult.of(users, total, page, size);
    }

    /**
     * 创建用户，前置校验用户名唯一性。
     *
     * @param user 用户实体（携带用户名、密码哈希、邮箱等字段）
     * @return 写入后的用户实体（主键已回填）
     * @throws BusinessException 当用户名已存在时抛出 {@link ErrorCode#USERNAME_EXISTS}
     */
    @Transactional
    public UserAccount createUser(UserAccount user) {
        if (userMapper.findByUsername(user.getUsername()) != null) {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }
        userMapper.insert(user);
        return user;
    }

    /**
     * 为用户分配角色，前置校验用户和角色均存在。
     *
     * @param userId 用户主键 ID
     * @param roleId 角色主键 ID
     * @throws BusinessException 当用户不存在时抛出 {@link ErrorCode#USER_NOT_FOUND}；
     *                           当角色不存在时抛出 {@link ErrorCode#ROLE_NOT_FOUND}
     */
    @Transactional
    public void assignRole(Long userId, Long roleId) {
        if (userMapper.findById(userId) == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        if (roleMapper.findById(roleId) == null) {
            throw new BusinessException(ErrorCode.ROLE_NOT_FOUND);
        }
        roleMapper.insertUserRole(userId, roleId);
    }

    /**
     * 撤销用户的指定角色，不存在的关联记录会被静默忽略。
     *
     * @param userId 用户主键 ID
     * @param roleId 角色主键 ID
     */
    @Transactional
    public void removeRole(Long userId, Long roleId) {
        roleMapper.deleteUserRole(userId, roleId);
    }

    /**
     * 更新用户状态，用于启用/禁用/锁定用户。
     *
     * @param userId 用户主键 ID
     * @param status 用户状态（如 ACTIVE、DISABLED、LOCKED）
     */
    @Transactional
    public void updateStatus(Long userId, String status) {
        userMapper.updateStatus(userId, status);
    }

    /**
     * 更新用户资料（邮箱、显示名）。
     *
     * <p>利用 UserMapper.update 的动态 SET 特性：仅更新非 null 字段，
     * null 字段保持原值不变。
     *
     * @param userId      用户主键 ID
     * @param email       新邮箱（可 null，表示不更新）
     * @param displayName 新显示名（可 null，表示不更新）
     * @throws BusinessException 当用户不存在时抛出 {@link ErrorCode#USER_NOT_FOUND}
     */
    @Transactional
    public void updateProfile(Long userId, String email, String displayName) {
        if (userMapper.findById(userId) == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        UserAccount user = new UserAccount();
        user.setId(userId);
        user.setEmail(email);
        user.setDisplayName(displayName);
        userMapper.update(user);
    }

    /**
     * 管理员重置用户密码。
     *
     * <p>密码强度校验：至少 8 位且同时包含字母和数字。
     * 密码通过 BCrypt 哈希后存储，用户状态设为 PASSWORD_RESET（要求用户下次登录时修改密码）。
     *
     * @param userId      用户主键 ID
     * @param newPassword 新明文密码
     * @throws BusinessException 当用户不存在时抛出 {@link ErrorCode#USER_NOT_FOUND}；
     *                           当密码强度不足时抛出 {@link ErrorCode#PASSWORD_TOO_WEAK}
     */
    @Transactional
    public void resetPassword(Long userId, String newPassword) {
        if (userMapper.findById(userId) == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        if (!isValidPassword(newPassword)) {
            throw new BusinessException(ErrorCode.PASSWORD_TOO_WEAK);
        }
        String passwordHash = passwordEncoder.encode(newPassword);
        userMapper.updatePassword(userId, passwordHash, "PASSWORD_RESET");
    }

    /**
     * 删除用户：先清除用户-角色关联，再删除用户记录。
     *
     * <p>用户创建的 workflow/agent/mcp_server 等资源不级联删除，
     * owner_id 会变成悬空引用（前端列表通过 LEFT JOIN 显示"已删除用户"）。
     *
     * @param userId 用户主键 ID
     * @throws BusinessException 当用户不存在时抛出 {@link ErrorCode#USER_NOT_FOUND}
     */
    @Transactional
    public void deleteUser(Long userId) {
        if (userMapper.findById(userId) == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        // 先清除用户-角色关联，避免外键约束冲突
        roleMapper.deleteAllUserRoles(userId);
        // 再删除用户记录
        userMapper.deleteById(userId);
    }

    /**
     * 校验密码强度：至少 8 位且同时包含字母和数字。
     *
     * @param password 待校验的明文密码
     * @return 强度达标返回 true，否则返回 false
     */
    private boolean isValidPassword(String password) {
        if (password == null || password.length() < 8) {
            return false;
        }
        return password.matches(".*[a-zA-Z].*") && password.matches(".*\\d.*");
    }
}
