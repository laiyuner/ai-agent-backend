package com.agentforge.user.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.security.JwtTokenProvider;
import com.agentforge.security.SecurityUtils;
import com.agentforge.user.dto.LoginRequest;
import com.agentforge.user.dto.LoginResponse;
import com.agentforge.user.dto.UpdateProfileRequest;
import com.agentforge.user.dto.UserInfoResponse;
import com.agentforge.user.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    /** refresh token cookie 名称 */
    private static final String REFRESH_COOKIE_NAME = "agentforge_refresh_token";

    private final AuthService authService;
    private final JwtTokenProvider tokenProvider;
    /** 是否为开发环境（影响 cookie 的 Secure 标志） */
    private final boolean isDev;

    public AuthController(AuthService authService,
                          JwtTokenProvider tokenProvider,
                          @Value("${spring.profiles.active:dev}") String activeProfile) {
        this.authService = authService;
        this.tokenProvider = tokenProvider;
        this.isDev = "dev".equals(activeProfile);
    }

    /**
     * 登录：返回 access token（response body）+ refresh token（httpOnly cookie）。
     *
     * <p>refresh token 通过 Set-Cookie 下发，前端 JS 无法读取，防止 XSS 偷取。
     * access token 仍在 body 中返回，由前端存入内存。
     */
    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request,
                                            HttpServletResponse response) {
        LoginResponse loginResponse = authService.login(request);
        setRefreshTokenCookie(response, loginResponse.getRefreshToken());
        // body 中不再返回 refreshToken（已在 cookie 中），置 null 避免泄露
        loginResponse.setRefreshToken(null);
        return ApiResponse.success(loginResponse);
    }

    /**
     * 刷新 access token：从 httpOnly cookie 中读取 refresh token，返回新的 access token。
     *
     * <p>同时通过 Set-Cookie 下发新的 refresh token（轮换机制）。
     * 前端无需在请求体中传 refreshToken，浏览器自动携带 cookie。
     */
    @PostMapping("/refresh")
    public ApiResponse<LoginResponse> refresh(HttpServletRequest request,
                                              HttpServletResponse response) {
        String refreshToken = extractRefreshTokenFromCookie(request);
        if (refreshToken == null) {
            // 没有 cookie 或 cookie 已过期，抛 401 让前端跳登录页
            throw new com.agentforge.common.BusinessException(com.agentforge.common.ErrorCode.UNAUTHORIZED);
        }

        LoginResponse loginResponse = authService.refresh(refreshToken);
        setRefreshTokenCookie(response, loginResponse.getRefreshToken());
        loginResponse.setRefreshToken(null);
        return ApiResponse.success(loginResponse);
    }

    /**
     * 登出：撤销 access token（从 Authorization header）和 refresh token（从 cookie）。
     *
     * <p>同时清除 refresh token cookie，使浏览器立即删除。
     */
    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request,
                                    HttpServletResponse response) {
        String accessToken = extractToken(request);
        String refreshToken = extractRefreshTokenFromCookie(request);
        if (accessToken != null || refreshToken != null) {
            authService.logout(accessToken, refreshToken);
        }
        clearRefreshTokenCookie(response);
        return ApiResponse.success();
    }

    @GetMapping("/me")
    public ApiResponse<UserInfoResponse> getCurrentUser() {
        return ApiResponse.success(authService.getCurrentUserInfo());
    }

    @PutMapping("/me")
    public ApiResponse<Void> updateProfile(@Valid @RequestBody UpdateProfileRequest request) {
        Long userId = SecurityUtils.requireCurrentUser().getUserId();
        authService.updateProfile(userId, request);
        return ApiResponse.success();
    }

    // ===== 私有方法 =====

    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7);
        }
        return null;
    }

    /** 从 cookie 中提取 refresh token */
    private String extractRefreshTokenFromCookie(HttpServletRequest request) {
        jakarta.servlet.http.Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (jakarta.servlet.http.Cookie cookie : cookies) {
                if (REFRESH_COOKIE_NAME.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    /**
     * 设置 refresh token 到 httpOnly cookie。
     *
     * <p>属性说明：
     * <ul>
     *   <li>httpOnly：JS 无法通过 document.cookie 读取，防 XSS</li>
     *   <li>Secure：仅 HTTPS 传输（开发环境 http://localhost 豁免）</li>
     *   <li>SameSite=Lax：允许跨站 GET 但阻止跨站 POST，防 CSRF</li>
     *   <li>Path=/api/v1/auth：仅认证接口携带，减少不必要的 cookie 传输</li>
     * </ul>
     */
    private void setRefreshTokenCookie(HttpServletResponse response, String refreshToken) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, refreshToken)
                .httpOnly(true)
                .secure(!isDev) // 开发环境 http 不需要 Secure
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(Duration.ofSeconds(tokenProvider.getRefreshTokenExpirySeconds()))
                .build();
        response.addHeader("Set-Cookie", cookie.toString());
    }

    /** 清除 refresh token cookie */
    private void clearRefreshTokenCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(!isDev)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(Duration.ZERO)
                .build();
        response.addHeader("Set-Cookie", cookie.toString());
    }
}
