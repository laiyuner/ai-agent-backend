package com.agentforge.user.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.security.JwtAuthFilter;
import com.agentforge.security.JwtTokenProvider;
import com.agentforge.security.LoginUser;
import com.agentforge.user.dto.LoginRequest;
import com.agentforge.user.dto.LoginResponse;
import com.agentforge.user.dto.UpdateProfileRequest;
import com.agentforge.user.entity.UserAccount;
import com.agentforge.user.mapper.PermissionMapper;
import com.agentforge.user.mapper.RoleMapper;
import com.agentforge.user.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserMapper userMapper;
    @Mock
    private RoleMapper roleMapper;
    @Mock
    private PermissionMapper permissionMapper;
    @Mock
    private JwtTokenProvider tokenProvider;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOps;
    @Mock
    private JwtAuthFilter jwtAuthFilter;

    private BCryptPasswordEncoder passwordEncoder;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(12);
        authService = new AuthService(userMapper, roleMapper, permissionMapper,
                tokenProvider, passwordEncoder, redisTemplate, jwtAuthFilter);
    }

    @Test
    void login_validCredentials_shouldReturnTokens() {
        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("password123"));
        user.setStatus("ACTIVE");
        when(userMapper.findByUsername("alice")).thenReturn(user);
        when(roleMapper.findByUserId(1L)).thenReturn(List.of());
        when(permissionMapper.findPermissionCodesByUserId(1L)).thenReturn(List.of("agent:read"));
        when(tokenProvider.generateAccessToken(any())).thenReturn("access-token");
        when(tokenProvider.generateRefreshToken(any())).thenReturn("refresh-token");
        when(tokenProvider.getAccessTokenExpirySeconds()).thenReturn(7200L);

        LoginResponse response = authService.login(new LoginRequest("alice", "password123"));

        assertEquals("access-token", response.getAccessToken());
        assertEquals("refresh-token", response.getRefreshToken());
        assertEquals(7200, response.getExpiresIn());
        verify(userMapper).updateLastLoginAt(eq(1L), any(OffsetDateTime.class));
    }

    @Test
    void login_userNotFound_shouldThrowInvalidCredentials() {
        when(userMapper.findByUsername("ghost")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest("ghost", "any")));
        assertEquals(ErrorCode.INVALID_CREDENTIALS, ex.getErrorCode());
    }

    @Test
    void login_wrongPassword_shouldThrowInvalidCredentials() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment("login:fail:alice")).thenReturn(1L);

        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("password123"));
        user.setStatus("ACTIVE");
        when(userMapper.findByUsername("alice")).thenReturn(user);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest("alice", "wrong")));
        assertEquals(ErrorCode.INVALID_CREDENTIALS, ex.getErrorCode());
    }

    @Test
    void login_disabledUser_shouldThrowUserDisabled() {
        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("password123"));
        user.setStatus("DISABLED");
        when(userMapper.findByUsername("alice")).thenReturn(user);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest("alice", "password123")));
        assertEquals(ErrorCode.USER_DISABLED, ex.getErrorCode());
    }

    @Test
    void login_passwordResetStatus_shouldReturnTokenButFlagIt() {
        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("password123"));
        user.setStatus("PASSWORD_RESET");
        when(userMapper.findByUsername("alice")).thenReturn(user);
        when(roleMapper.findByUserId(1L)).thenReturn(List.of());
        when(permissionMapper.findPermissionCodesByUserId(1L)).thenReturn(List.of());
        when(tokenProvider.generateAccessToken(any())).thenReturn("access-token");
        when(tokenProvider.generateRefreshToken(any())).thenReturn("refresh-token");
        when(tokenProvider.getAccessTokenExpirySeconds()).thenReturn(7200L);

        LoginResponse response = authService.login(new LoginRequest("alice", "password123"));

        assertTrue(response.isMustResetPassword());
    }

    @Test
    void login_fiveFailures_shouldLockUser() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment("login:fail:alice")).thenReturn(5L);

        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("password123"));
        user.setStatus("ACTIVE");
        when(userMapper.findByUsername("alice")).thenReturn(user);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest("alice", "wrong")));
        assertEquals(ErrorCode.USER_LOCKED, ex.getErrorCode());
        verify(redisTemplate).delete("login:fail:alice");
        verify(userMapper).updateStatus(1L, "LOCKED");
    }

    @Test
    void refresh_validRefreshToken_shouldReturnNewAccessToken() {
        when(jwtAuthFilter.isRefreshTokenRevoked("refresh-token")).thenReturn(false);
        when(tokenProvider.parseRefreshToken("refresh-token")).thenReturn(1L);
        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("alice");
        user.setStatus("ACTIVE");
        when(userMapper.findById(1L)).thenReturn(user);
        when(roleMapper.findByUserId(1L)).thenReturn(List.of());
        when(permissionMapper.findPermissionCodesByUserId(1L)).thenReturn(List.of());
        when(tokenProvider.generateAccessToken(any())).thenReturn("new-access-token");
        when(tokenProvider.generateRefreshToken(any())).thenReturn("new-refresh-token");
        when(tokenProvider.getAccessTokenExpirySeconds()).thenReturn(7200L);

        LoginResponse response = authService.refresh("refresh-token");

        assertEquals("new-access-token", response.getAccessToken());
    }

    @Test
    void refresh_disabledUser_shouldThrow() {
        when(jwtAuthFilter.isRefreshTokenRevoked("refresh-token")).thenReturn(false);
        when(tokenProvider.parseRefreshToken("refresh-token")).thenReturn(1L);
        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setStatus("DISABLED");
        when(userMapper.findById(1L)).thenReturn(user);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.refresh("refresh-token"));
        assertEquals(ErrorCode.USER_DISABLED, ex.getErrorCode());
    }

    @Test
    void refresh_revokedRefreshToken_shouldThrowTokenRevoked() {
        // 防御性测试：已登出的 refresh token 不得用于刷新
        when(jwtAuthFilter.isRefreshTokenRevoked("revoked-refresh-token")).thenReturn(true);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.refresh("revoked-refresh-token"));
        assertEquals(ErrorCode.TOKEN_REVOKED, ex.getErrorCode());
        // 不应继续解析 token 或查询用户
        verifyNoInteractions(tokenProvider);
        verifyNoInteractions(userMapper);
    }

    @Test
    void logout_withRefreshToken_shouldRevokeBothTokens() {
        // 登出时同时提交 refresh token：两个 token 都应被撤销
        when(tokenProvider.getTokenRemainingSeconds("access-token")).thenReturn(3600L);
        when(tokenProvider.getTokenRemainingSeconds("refresh-token")).thenReturn(86400L);

        authService.logout("access-token", "refresh-token");

        verify(jwtAuthFilter).revokeAccessToken("access-token", 3600L);
        verify(jwtAuthFilter).revokeRefreshToken("refresh-token", 86400L);
    }

    @Test
    void logout_withoutRefreshToken_shouldOnlyRevokeAccessToken() {
        // 不提交 refresh token 时仅撤销 access token
        when(tokenProvider.getTokenRemainingSeconds("access-token")).thenReturn(3600L);

        authService.logout("access-token", null);

        verify(jwtAuthFilter).revokeAccessToken("access-token", 3600L);
        verify(jwtAuthFilter, never()).revokeRefreshToken(anyString(), anyLong());
    }

    @Test
    void logout_expiredAccessToken_shouldNotRevoke() {
        // access token 已过期时（remaining=0），无需加入黑名单
        when(tokenProvider.getTokenRemainingSeconds("expired-token")).thenReturn(0L);

        authService.logout("expired-token", null);

        verify(jwtAuthFilter, never()).revokeAccessToken(anyString(), anyLong());
    }

    @Test
    void updateProfile_changePassword_shouldHashAndClearResetFlag() {
        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("oldpassword"));
        user.setStatus("PASSWORD_RESET");
        when(userMapper.findById(1L)).thenReturn(user);

        UpdateProfileRequest req = new UpdateProfileRequest();
        req.setDisplayName("Alice New");
        req.setOldPassword("oldpassword");
        req.setNewPassword("newpassword123");

        authService.updateProfile(1L, req);

        verify(userMapper).updatePassword(eq(1L), anyString(), eq("ACTIVE"));
        verify(userMapper).update(argThat(u -> "Alice New".equals(u.getDisplayName())));
    }

    @Test
    void updateProfile_weakPassword_shouldThrow() {
        UpdateProfileRequest req = new UpdateProfileRequest();
        req.setNewPassword("short");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.updateProfile(1L, req));
        assertEquals(ErrorCode.PASSWORD_TOO_WEAK, ex.getErrorCode());
    }

    @Test
    void updateProfile_disabledUserChangePassword_shouldKeepDisabledStatus() {
        // 防御性测试：被禁用的用户即使知道旧密码并修改密码，也不应自动激活
        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("oldpassword"));
        user.setStatus("DISABLED");
        when(userMapper.findById(1L)).thenReturn(user);

        UpdateProfileRequest req = new UpdateProfileRequest();
        req.setOldPassword("oldpassword");
        req.setNewPassword("newpassword123");

        authService.updateProfile(1L, req);

        // 期望状态保持为 DISABLED，必须由管理员显式激活
        verify(userMapper).updatePassword(eq(1L), anyString(), eq("DISABLED"));
    }

    @Test
    void updateProfile_lockedUserChangePassword_shouldKeepLockedStatus() {
        // 防御性测试：被锁定的用户改密后不应自动解锁
        UserAccount user = new UserAccount();
        user.setId(1L);
        user.setUsername("bob");
        user.setPasswordHash(passwordEncoder.encode("oldpassword"));
        user.setStatus("LOCKED");
        when(userMapper.findById(1L)).thenReturn(user);

        UpdateProfileRequest req = new UpdateProfileRequest();
        req.setOldPassword("oldpassword");
        req.setNewPassword("newpassword123");

        authService.updateProfile(1L, req);

        verify(userMapper).updatePassword(eq(1L), anyString(), eq("LOCKED"));
    }
}
