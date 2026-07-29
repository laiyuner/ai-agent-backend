package com.agentforge.user.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.common.PageResult;
import com.agentforge.user.dto.AssignRoleRequest;
import com.agentforge.user.dto.CreateUserRequest;
import com.agentforge.user.dto.UpdateProfileRequest;
import com.agentforge.user.entity.UserAccount;
import com.agentforge.user.service.UserService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

/**
 * 用户管理 API，对应 /api/v1/users 端点。
 *
 * <p>提供用户的分页查询、详情查看、创建、状态更新，以及用户-角色关联的分配与撤销。
 * 所有写操作和查询接口均通过 {@link PreAuthorize} 注解进行权限码校验，
 * 由 {@link com.agentforge.security.PermissionChecker} 执行实际鉴权。
 *
 * <p>响应统一封装在 {@link ApiResponse} 中；返回用户实体时会清空 passwordHash 字段，
 * 避免密码哈希泄露到接口层。
 */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;
    private final PasswordEncoder passwordEncoder;

    public UserController(UserService userService, PasswordEncoder passwordEncoder) {
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * 分页查询用户列表，需要 user:read 权限。
     *
     * @param page 页码（默认 1）
     * @param size 每页记录数（默认 20，上限 100）
     * @param keyword 过滤关键词（可选）
     * @return 分页用户列表，passwordHash 字段已清空
     */
    @GetMapping
    @PreAuthorize("@permissionChecker.check('user:read')")
    public ApiResponse<PageResult<UserAccount>> listUsers(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword) {
        if (size > 100) size = 100;
        PageResult<UserAccount> result = userService.listUsers(page, size, keyword);
        result.getItems().forEach(u -> u.setPasswordHash(null));
        return ApiResponse.success(result);
    }

    /**
     * 查询用户详情（含角色和权限码），需要 user:read 权限。
     *
     * @param id 用户主键 ID
     * @return 用户实体（含角色和权限），passwordHash 字段已清空
     */
    @GetMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('user:read')")
    public ApiResponse<UserAccount> getUser(@PathVariable Long id) {
        UserAccount user = userService.loadUserWithPermissions(id);
        user.setPasswordHash(null);
        return ApiResponse.success(user);
    }

    /**
     * 创建用户，需要 user:create 权限。
     *
     * <p>前置校验密码强度，密码哈希后写入，初始状态为 PASSWORD_RESET（要求首次登录重置密码）。
     *
     * @param request 创建用户请求体（用户名、密码、邮箱、显示名）
     * @return 创建后的用户实体，passwordHash 字段已清空
     * @throws BusinessException 当密码强度不足时抛出 {@link ErrorCode#PASSWORD_TOO_WEAK}；
     *                           当用户名已存在时抛出 {@link ErrorCode#USERNAME_EXISTS}
     */
    @PostMapping
    @PreAuthorize("@permissionChecker.check('user:create')")
    public ApiResponse<UserAccount> createUser(@Valid @RequestBody CreateUserRequest request) {
        if (!isValidPassword(request.getPassword())) {
            throw new BusinessException(ErrorCode.PASSWORD_TOO_WEAK);
        }
        UserAccount user = new UserAccount();
        user.setUsername(request.getUsername());
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setEmail(request.getEmail());
        user.setDisplayName(request.getDisplayName());
        user.setStatus("PASSWORD_RESET");
        UserAccount created = userService.createUser(user);
        created.setPasswordHash(null);
        return ApiResponse.success(created);
    }

    /**
     * 更新用户状态，需要 user:update 权限。
     *
     * @param id 用户主键 ID
     * @param status 用户状态（如 ACTIVE、DISABLED、LOCKED）
     * @return 空数据的成功响应
     */
    @PutMapping("/{id}/status")
    @PreAuthorize("@permissionChecker.check('user:update')")
    public ApiResponse<Void> updateStatus(@PathVariable Long id, @RequestParam String status) {
        userService.updateStatus(id, status);
        return ApiResponse.success();
    }

    /**
     * 为用户分配角色，需要 user:assign_role 权限。
     *
     * @param id 用户主键 ID
     * @param request 分配角色请求体（携带 roleId）
     * @return 空数据的成功响应
     */
    @PostMapping("/{id}/roles")
    @PreAuthorize("@permissionChecker.check('user:assign_role')")
    public ApiResponse<Void> assignRole(@PathVariable Long id, @Valid @RequestBody AssignRoleRequest request) {
        userService.assignRole(id, request.getRoleId());
        return ApiResponse.success();
    }

    /**
     * 撤销用户的指定角色，需要 user:assign_role 权限。
     *
     * @param id 用户主键 ID
     * @param roleId 角色主键 ID
     * @return 空数据的成功响应
     */
    @DeleteMapping("/{id}/roles/{roleId}")
    @PreAuthorize("@permissionChecker.check('user:assign_role')")
    public ApiResponse<Void> removeRole(@PathVariable Long id, @PathVariable Long roleId) {
        userService.removeRole(id, roleId);
        return ApiResponse.success();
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

    /**
     * 更新用户资料（邮箱、显示名），需要 user:update 权限。
     *
     * <p>管理员可通过此接口更新其他用户的邮箱和显示名。
     * null 字段保持原值不变。
     *
     * @param id      用户主键 ID
     * @param request 更新请求体（携带 email 和 displayName，均可选）
     * @return 空数据的成功响应
     * @throws BusinessException 当用户不存在时抛出 {@link ErrorCode#USER_NOT_FOUND}
     */
    @PutMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('user:update')")
    public ApiResponse<Void> updateProfile(@PathVariable Long id, @Valid @RequestBody UpdateProfileRequest request) {
        userService.updateProfile(id, request.getEmail(), request.getDisplayName());
        return ApiResponse.success();
    }

    /**
     * 管理员重置用户密码，需要 user:reset_password 权限。
     *
     * <p>密码重置后用户状态变为 PASSWORD_RESET，要求下次登录时修改密码。
     * 新密码需满足强度要求：至少 8 位且同时包含字母和数字。
     *
     * @param id          用户主键 ID
     * @param newPassword 新明文密码（query param）
     * @return 空数据的成功响应
     * @throws BusinessException 当用户不存在时抛出 {@link ErrorCode#USER_NOT_FOUND}；
     *                           当密码强度不足时抛出 {@link ErrorCode#PASSWORD_TOO_WEAK}
     */
    @PutMapping("/{id}/password")
    @PreAuthorize("@permissionChecker.check('user:reset_password')")
    public ApiResponse<Void> resetPassword(@PathVariable Long id, @RequestParam String newPassword) {
        userService.resetPassword(id, newPassword);
        return ApiResponse.success();
    }

    /**
     * 删除用户，需要 user:delete 权限。
     *
     * <p>物理删除用户记录，同时清除用户-角色关联。
     * 用户创建的 workflow/agent/mcp_server 等资源不级联删除。
     *
     * @param id 用户主键 ID
     * @return 空数据的成功响应
     * @throws BusinessException 当用户不存在时抛出 {@link ErrorCode#USER_NOT_FOUND}
     */
    @DeleteMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('user:delete')")
    public ApiResponse<Void> deleteUser(@PathVariable Long id) {
        userService.deleteUser(id);
        return ApiResponse.success();
    }
}
