package com.agentforge.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class JwtTokenProvider {

    private final SecretKey key;
    private final long accessTokenExpiryMs;
    private final long refreshTokenExpiryMs;

    public JwtTokenProvider(
            @Value("${agentforge.jwt.secret}") String secret,
            @Value("${agentforge.jwt.access-token-expiry-seconds}") long accessTokenExpirySeconds,
            @Value("${agentforge.jwt.refresh-token-expiry-seconds}") long refreshTokenExpirySeconds) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTokenExpiryMs = accessTokenExpirySeconds * 1000L;
        this.refreshTokenExpiryMs = refreshTokenExpirySeconds * 1000L;
    }

    public String generateAccessToken(LoginUser user) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + accessTokenExpiryMs);

        Map<String, Object> claims = new HashMap<>();
        claims.put("username", user.getUsername());
        claims.put("email", user.getEmail());
        claims.put("displayName", user.getDisplayName());
        claims.put("roles", user.getRoles());
        claims.put("permissions", user.getPermissions());
        claims.put("type", "access");

        return Jwts.builder()
                .subject(String.valueOf(user.getUserId()))
                .claims(claims)
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key)
                .compact();
    }

    public String generateRefreshToken(LoginUser user) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + refreshTokenExpiryMs);

        Map<String, Object> claims = new HashMap<>();
        claims.put("type", "refresh");

        return Jwts.builder()
                .subject(String.valueOf(user.getUserId()))
                .claims(claims)
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key)
                .compact();
    }

    public LoginUser parseAccessToken(String token) {
        Claims claims = parseClaims(token);
        if (!"access".equals(claims.get("type", String.class))) {
            throw new JwtException("Invalid token type, expected access");
        }
        Long userId = Long.parseLong(claims.getSubject());
        String username = claims.get("username", String.class);
        String email = claims.get("email", String.class);
        String displayName = claims.get("displayName", String.class);
        @SuppressWarnings("unchecked")
        List<String> roles = claims.get("roles", List.class);
        @SuppressWarnings("unchecked")
        List<String> permissions = claims.get("permissions", List.class);
        return new LoginUser(userId, username, email, displayName, roles, permissions);
    }

    public Long parseRefreshToken(String token) {
        Claims claims = parseClaims(token);
        if (!"refresh".equals(claims.get("type", String.class))) {
            throw new JwtException("Invalid token type, expected refresh");
        }
        return Long.parseLong(claims.getSubject());
    }

    public String extractJti(String token) {
        return parseClaims(token).getId();
    }

    public long getAccessTokenExpirySeconds() {
        return accessTokenExpiryMs / 1000L;
    }

    public long getRefreshTokenExpirySeconds() {
        return refreshTokenExpiryMs / 1000L;
    }

    /**
     * 计算 token 的剩余有效期（秒）。
     * 用于在撤销 token 时设置黑名单 key 的 TTL——
     * TTL 应等于 token 剩余有效期，过期后黑名单 key 自动清理。
     *
     * <p>如果 token 已过期（expiration 在当前时间之前），返回 0。
     * 这种情况下 token 本身已失效，无需加入黑名单。
     */
    public long getTokenRemainingSeconds(String token) {
        try {
            Claims claims = parseClaims(token);
            Date expiration = claims.getExpiration();
            long remainingMs = expiration.getTime() - System.currentTimeMillis();
            return Math.max(0, remainingMs / 1000L);
        } catch (JwtException e) {
            // token 无效或已过期，无需加入黑名单
            return 0;
        }
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
