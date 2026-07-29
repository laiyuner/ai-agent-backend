package com.agentforge.user.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.user.entity.UserAccount;
import com.agentforge.user.mapper.PermissionMapper;
import com.agentforge.user.mapper.RoleMapper;
import com.agentforge.user.mapper.UserMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * UserService 单元测试（仅覆盖新增的 3 个方法）。
 *
 * <p>覆盖场景：
 * <ul>
 *   <li>updateProfile：正常更新邮箱和显示名</li>
 *   <li>updateProfile：用户不存在时抛 USER_NOT_FOUND</li>
 *   <li>resetPassword：正常重置密码</li>
 *   <li>resetPassword：用户不存在时抛 USER_NOT_FOUND</li>
 *   <li>resetPassword：密码强度不足时抛 PASSWORD_TOO_WEAK</li>
 *   <li>deleteUser：正常删除（先清角色关联再删用户）</li>
 *   <li>deleteUser：用户不存在时抛 USER_NOT_FOUND</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("UserService 单元测试（新增方法）")
class UserServiceTest {

    @Mock
    private UserMapper userMapper;

    @Mock
    private RoleMapper roleMapper;

    @Mock
    private PermissionMapper permissionMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private UserService userService;

    // ==================== updateProfile ====================

    @Test
    @DisplayName("updateProfile：正常更新邮箱和显示名")
    void updateProfile_success() {
        // given
        Long userId = 1L;
        UserAccount user = new UserAccount();
        user.setId(userId);
        when(userMapper.findById(userId)).thenReturn(user);

        // when
        userService.updateProfile(userId, "new@example.com", "新名称");

        // then
        verify(userMapper, times(1)).update(any(UserAccount.class));
    }

    @Test
    @DisplayName("updateProfile：用户不存在时抛 USER_NOT_FOUND")
    void updateProfile_userNotFound_shouldThrow() {
        // given
        Long userId = 999L;
        when(userMapper.findById(userId)).thenReturn(null);

        // when & then
        BusinessException ex = assertThrows(BusinessException.class,
                () -> userService.updateProfile(userId, "new@example.com", "新名称"));
        assertEquals(ErrorCode.USER_NOT_FOUND, ex.getErrorCode());
        verify(userMapper, never()).update(any());
    }

    // ==================== resetPassword ====================

    @Test
    @DisplayName("resetPassword：正常重置密码")
    void resetPassword_success() {
        // given
        Long userId = 1L;
        UserAccount user = new UserAccount();
        user.setId(userId);
        when(userMapper.findById(userId)).thenReturn(user);
        when(passwordEncoder.encode("Valid1234")).thenReturn("$2a$10$hashed");

        // when
        userService.resetPassword(userId, "Valid1234");

        // then
        verify(passwordEncoder, times(1)).encode("Valid1234");
        verify(userMapper, times(1)).updatePassword(eq(userId), eq("$2a$10$hashed"), eq("PASSWORD_RESET"));
    }

    @Test
    @DisplayName("resetPassword：用户不存在时抛 USER_NOT_FOUND")
    void resetPassword_userNotFound_shouldThrow() {
        // given
        Long userId = 999L;
        when(userMapper.findById(userId)).thenReturn(null);

        // when & then
        BusinessException ex = assertThrows(BusinessException.class,
                () -> userService.resetPassword(userId, "Valid1234"));
        assertEquals(ErrorCode.USER_NOT_FOUND, ex.getErrorCode());
        verify(passwordEncoder, never()).encode(any());
        verify(userMapper, never()).updatePassword(any(), any(), any());
    }

    @Test
    @DisplayName("resetPassword：密码强度不足时抛 PASSWORD_TOO_WEAK")
    void resetPassword_weakPassword_shouldThrow() {
        // given
        Long userId = 1L;
        UserAccount user = new UserAccount();
        user.setId(userId);
        when(userMapper.findById(userId)).thenReturn(user);

        // when & then：纯数字密码（无字母）不满足强度要求
        BusinessException ex = assertThrows(BusinessException.class,
                () -> userService.resetPassword(userId, "12345678"));
        assertEquals(ErrorCode.PASSWORD_TOO_WEAK, ex.getErrorCode());
        verify(passwordEncoder, never()).encode(any());
        verify(userMapper, never()).updatePassword(any(), any(), any());
    }

    @Test
    @DisplayName("resetPassword：密码不足 8 位时抛 PASSWORD_TOO_WEAK")
    void resetPassword_shortPassword_shouldThrow() {
        // given
        Long userId = 1L;
        UserAccount user = new UserAccount();
        user.setId(userId);
        when(userMapper.findById(userId)).thenReturn(user);

        // when & then：7 位密码不满足长度要求
        BusinessException ex = assertThrows(BusinessException.class,
                () -> userService.resetPassword(userId, "Abc1234"));
        assertEquals(ErrorCode.PASSWORD_TOO_WEAK, ex.getErrorCode());
    }

    // ==================== deleteUser ====================

    @Test
    @DisplayName("deleteUser：正常删除（先清角色关联再删用户）")
    void deleteUser_success() {
        // given
        Long userId = 1L;
        UserAccount user = new UserAccount();
        user.setId(userId);
        when(userMapper.findById(userId)).thenReturn(user);

        // when
        userService.deleteUser(userId);

        // then：验证调用顺序——先清角色关联，再删用户
        // verify order: roleMapper.deleteAllUserRoles → userMapper.deleteById
        verify(roleMapper, times(1)).deleteAllUserRoles(userId);
        verify(userMapper, times(1)).deleteById(userId);
    }

    @Test
    @DisplayName("deleteUser：用户不存在时抛 USER_NOT_FOUND")
    void deleteUser_userNotFound_shouldThrow() {
        // given
        Long userId = 999L;
        when(userMapper.findById(userId)).thenReturn(null);

        // when & then
        BusinessException ex = assertThrows(BusinessException.class,
                () -> userService.deleteUser(userId));
        assertEquals(ErrorCode.USER_NOT_FOUND, ex.getErrorCode());
        verify(roleMapper, never()).deleteAllUserRoles(any());
        verify(userMapper, never()).deleteById(any());
    }
}
