package com.agentforge.user.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.security.JwtAuthFilter;
import com.agentforge.security.JwtTokenProvider;
import com.agentforge.security.LoginUser;
import com.agentforge.security.SecurityUtils;
import com.agentforge.user.dto.LoginRequest;
import com.agentforge.user.dto.LoginResponse;
import com.agentforge.user.dto.UpdateProfileRequest;
import com.agentforge.user.dto.UserInfoResponse;
import com.agentforge.user.entity.UserAccount;
import com.agentforge.user.mapper.PermissionMapper;
import com.agentforge.user.mapper.RoleMapper;
import com.agentforge.user.mapper.UserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String LOGIN_FAIL_PREFIX = "login:fail:";
    private static final int MAX_LOGIN_FAILURES = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private final UserMapper userMapper;
    private final RoleMapper roleMapper;
    private final PermissionMapper permissionMapper;
    private final JwtTokenProvider tokenProvider;
    private final PasswordEncoder passwordEncoder;
    private final StringRedisTemplate redisTemplate;
    private final JwtAuthFilter jwtAuthFilter;

    public AuthService(UserMapper userMapper, RoleMapper roleMapper, PermissionMapper permissionMapper,
                       JwtTokenProvider tokenProvider, PasswordEncoder passwordEncoder,
                       StringRedisTemplate redisTemplate, JwtAuthFilter jwtAuthFilter) {
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.permissionMapper = permissionMapper;
        this.tokenProvider = tokenProvider;
        this.passwordEncoder = passwordEncoder;
        this.redisTemplate = redisTemplate;
        this.jwtAuthFilter = jwtAuthFilter;
    }

    public LoginResponse login(LoginRequest request) {
        UserAccount user = userMapper.findByUsername(request.getUsername());
        if (user == null) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        if ("DISABLED".equals(user.getStatus())) {
            throw new BusinessException(ErrorCode.USER_DISABLED);
        }
        if ("LOCKED".equals(user.getStatus())) {
            throw new BusinessException(ErrorCode.USER_LOCKED);
        }

        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            recordLoginFailure(user);
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        clearLoginFailures(user.getUsername());

        LoginUser loginUser = buildLoginUser(user);
        String accessToken = tokenProvider.generateAccessToken(loginUser);
        String refreshToken = tokenProvider.generateRefreshToken(loginUser);

        userMapper.updateLastLoginAt(user.getId(), OffsetDateTime.now());

        boolean mustReset = "PASSWORD_RESET".equals(user.getStatus());
        return LoginResponse.of(accessToken, refreshToken,
                tokenProvider.getAccessTokenExpirySeconds(), mustReset,
                UserInfoResponse.from(user), loginUser.getPermissions());
    }

    public LoginResponse refresh(String refreshToken) {
        // 先检查 refresh token 是否已被撤销（登出时加入黑名单）
        // 防止被盗的 refresh token 在 7 天有效期内持续换取新 access token
        if (jwtAuthFilter.isRefreshTokenRevoked(refreshToken)) {
            throw new BusinessException(ErrorCode.TOKEN_REVOKED);
        }

        Long userId = tokenProvider.parseRefreshToken(refreshToken);
        UserAccount user = userMapper.findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        if (!"ACTIVE".equals(user.getStatus()) && !"PASSWORD_RESET".equals(user.getStatus())) {
            throw new BusinessException(ErrorCode.USER_DISABLED);
        }

        LoginUser loginUser = buildLoginUser(user);
        String newAccessToken = tokenProvider.generateAccessToken(loginUser);
        // Refresh token 轮换：每次刷新都签发新的 refresh token，
        // 旧的 refresh token 不主动撤销（避免并发刷新时互相踢出），
        // 但旧 token 会在自然过期后失效
        String newRefreshToken = tokenProvider.generateRefreshToken(loginUser);

        boolean mustReset = "PASSWORD_RESET".equals(user.getStatus());
        return LoginResponse.of(newAccessToken, newRefreshToken,
                tokenProvider.getAccessTokenExpirySeconds(), mustReset,
                UserInfoResponse.from(user), loginUser.getPermissions());
    }

    /**
     * 登出：撤销 access token，并可选撤销 refresh token。
     *
     * <p>必须同时撤销 refresh token，否则被盗的 refresh token 仍可在
     * 7 天有效期内调用 /api/v1/auth/refresh 持续获取新 access token，
     * 使登出形同虚设。
     *
     * @param accessToken  从 Authorization header 提取的 access token
     * @param refreshToken 可选，客户端提交的 refresh token。为 null 时仅撤销 access token
     */
    public void logout(String accessToken, String refreshToken) {
        long accessRemaining = tokenProvider.getTokenRemainingSeconds(accessToken);
        if (accessRemaining > 0) {
            jwtAuthFilter.revokeAccessToken(accessToken, accessRemaining);
        }

        if (refreshToken != null && !refreshToken.isBlank()) {
            long refreshRemaining = tokenProvider.getTokenRemainingSeconds(refreshToken);
            if (refreshRemaining > 0) {
                jwtAuthFilter.revokeRefreshToken(refreshToken, refreshRemaining);
            }
        }
    }

    public UserInfoResponse getCurrentUserInfo() {
        Long userId = SecurityUtils.requireCurrentUser().getUserId();
        UserAccount user = userMapper.findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        user.setRoles(roleMapper.findByUserId(userId));
        UserInfoResponse response = UserInfoResponse.from(user);
        // 填充权限码列表：前端以 /auth/me 返回的 permissions 作为
        // 导航/路由/按钮显隐的唯一权限事实来源，页面刷新后不依赖角色推断
        response.setPermissions(permissionMapper.findPermissionCodesByUserId(userId));
        return response;
    }

    @Transactional
    public void updateProfile(Long userId, UpdateProfileRequest request) {
        if (request.getNewPassword() != null && !isValidPassword(request.getNewPassword())) {
            throw new BusinessException(ErrorCode.PASSWORD_TOO_WEAK);
        }

        UserAccount user = userMapper.findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }

        if (request.getDisplayName() != null || request.getEmail() != null) {
            if (request.getDisplayName() != null) {
                user.setDisplayName(request.getDisplayName());
            }
            if (request.getEmail() != null) {
                user.setEmail(request.getEmail());
            }
            userMapper.update(user);
        }

        if (request.getNewPassword() != null) {
            if (request.getOldPassword() == null
                    || !passwordEncoder.matches(request.getOldPassword(), user.getPasswordHash())) {
                throw new BusinessException(ErrorCode.INVALID_CREDENTIALS, "旧密码不正确");
            }
            // 仅当用户处于 PASSWORD_RESET 状态时改密后才转为 ACTIVE；
            // DISABLED/LOCKED 用户改密后保留原状态，需管理员介入才能激活，
            // 防止被禁用的账户通过改密自动复活绕过管理管控
            String newStatus = "PASSWORD_RESET".equals(user.getStatus()) ? "ACTIVE" : user.getStatus();
            userMapper.updatePassword(userId, passwordEncoder.encode(request.getNewPassword()), newStatus);
        }
    }

    private LoginUser buildLoginUser(UserAccount user) {
        List<String> roleNames = roleMapper.findByUserId(user.getId()).stream()
                .map(r -> r.getName())
                .toList();
        List<String> permissions = permissionMapper.findPermissionCodesByUserId(user.getId());
        return new LoginUser(user.getId(), user.getUsername(), user.getEmail(),
                user.getDisplayName(), roleNames, permissions);
    }

    private void recordLoginFailure(UserAccount user) {
        String key = LOGIN_FAIL_PREFIX + user.getUsername();
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redisTemplate.expire(key, LOCK_DURATION);
        }
        if (count != null && count >= MAX_LOGIN_FAILURES) {
            log.warn("用户 {} 连续登录失败 {} 次，锁定账户", user.getUsername(), count);
            userMapper.updateStatus(user.getId(), "LOCKED");
            redisTemplate.delete(key);
            throw new BusinessException(ErrorCode.USER_LOCKED);
        }
    }

    private void clearLoginFailures(String username) {
        redisTemplate.delete(LOGIN_FAIL_PREFIX + username);
    }

    private boolean isValidPassword(String password) {
        if (password == null || password.length() < 8) {
            return false;
        }
        boolean hasLetter = password.matches(".*[a-zA-Z].*");
        boolean hasDigit = password.matches(".*\\d.*");
        return hasLetter && hasDigit;
    }
}
