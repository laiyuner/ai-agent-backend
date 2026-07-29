package com.agentforge.security;

import com.agentforge.common.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";
    /**
     * Access token 黑名单 key 前缀。
     * Value 无意义（"1"），TTL 设为 token 剩余有效期，过期后自动清理。
     */
    private static final String ACCESS_BLACKLIST_PREFIX = "jwt:blacklist:access:";
    /**
     * Refresh token 黑名单 key 前缀。
     * 与 access token 黑名单分开存储，便于独立审计和清理。
     */
    private static final String REFRESH_BLACKLIST_PREFIX = "jwt:blacklist:refresh:";

    private final JwtTokenProvider tokenProvider;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public JwtAuthFilter(JwtTokenProvider tokenProvider,
                         StringRedisTemplate redisTemplate,
                         ObjectMapper objectMapper) {
        this.tokenProvider = tokenProvider;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                     HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {
        String token = extractToken(request);
        if (token == null) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            if (isAccessTokenRevoked(token)) {
                writeError(response, HttpStatus.UNAUTHORIZED, ErrorCode.TOKEN_REVOKED);
                return;
            }

            LoginUser loginUser = tokenProvider.parseAccessToken(token);

            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(loginUser, null, Collections.emptyList());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);

        } catch (ExpiredJwtException e) {
            log.warn("JWT 已过期：{}", e.getMessage());
            writeError(response, HttpStatus.UNAUTHORIZED, ErrorCode.TOKEN_EXPIRED);
            return;
        } catch (JwtException e) {
            log.warn("JWT 解析失败：{}", e.getMessage());
            writeError(response, HttpStatus.UNAUTHORIZED, ErrorCode.TOKEN_INVALID);
            return;
        }

        filterChain.doFilter(request, response);
    }

    /**
     * 检查 access token 是否已被撤销（在黑名单中）。
     * 注意：此方法会解析 token 提取 jti，但不验签——验签由后续 parseAccessToken 完成。
     * 这样顺序保证：无效 token 不会触发 Redis 查询（先验签失败被 JwtException 捕获）。
     */
    private boolean isAccessTokenRevoked(String token) {
        String jti = tokenProvider.extractJti(token);
        Boolean exists = redisTemplate.hasKey(ACCESS_BLACKLIST_PREFIX + jti);
        return Boolean.TRUE.equals(exists);
    }

    /**
     * 检查 refresh token 是否已被撤销。
     * 在 /api/v1/auth/refresh 接口中调用，防止已登出的 refresh token 被盗用。
     */
    public boolean isRefreshTokenRevoked(String refreshToken) {
        String jti = tokenProvider.extractJti(refreshToken);
        Boolean exists = redisTemplate.hasKey(REFRESH_BLACKLIST_PREFIX + jti);
        return Boolean.TRUE.equals(exists);
    }

    /**
     * 撤销 access token：将 jti 加入黑名单，TTL 为 token 剩余有效期。
     */
    public void revokeAccessToken(String token, long remainingSeconds) {
        String jti = tokenProvider.extractJti(token);
        redisTemplate.opsForValue().set(ACCESS_BLACKLIST_PREFIX + jti, "1", Duration.ofSeconds(remainingSeconds));
    }

    /**
     * 撤销 refresh token：将 jti 加入黑名单，TTL 为 token 剩余有效期。
     * 登出时必须同时撤销 access 和 refresh token，否则被盗的 refresh token
     * 仍可在 7 天有效期内换取新的 access token，绕过登出。
     */
    public void revokeRefreshToken(String refreshToken, long remainingSeconds) {
        String jti = tokenProvider.extractJti(refreshToken);
        redisTemplate.opsForValue().set(REFRESH_BLACKLIST_PREFIX + jti, "1", Duration.ofSeconds(remainingSeconds));
    }

    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            return header.substring(BEARER_PREFIX.length());
        }
        return null;
    }

    private void writeError(HttpServletResponse response, HttpStatus status, ErrorCode errorCode) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        Map<String, Object> body = new HashMap<>();
        body.put("code", errorCode.getCode());
        body.put("message", errorCode.getMessage());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
