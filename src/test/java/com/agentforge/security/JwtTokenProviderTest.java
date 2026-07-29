package com.agentforge.security;

import io.jsonwebtoken.ExpiredJwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokenProviderTest {

    private JwtTokenProvider tokenProvider;

    @BeforeEach
    void setUp() {
        String secret = "test-secret-key-must-be-at-least-256-bits-long-for-hs256-algorithm";
        tokenProvider = new JwtTokenProvider(secret, 7200, 604800);
    }

    @Test
    void generateAccessToken_shouldContainSubjectUsernameAndRoles() {
        LoginUser user = new LoginUser(1L, "alice", "alice@test.com", "Alice",
                List.of("DEVELOPER"), List.of("agent:create", "agent:read"));

        String token = tokenProvider.generateAccessToken(user);

        assertNotNull(token);
        LoginUser parsed = tokenProvider.parseAccessToken(token);
        assertEquals(1L, parsed.getUserId());
        assertEquals("alice", parsed.getUsername());
        assertEquals(List.of("DEVELOPER"), parsed.getRoles());
    }

    @Test
    void generateRefreshToken_shouldContainOnlySubject() {
        LoginUser user = new LoginUser(1L, "alice", "alice@test.com", "Alice",
                List.of("DEVELOPER"), List.of("agent:create"));

        String token = tokenProvider.generateRefreshToken(user);

        assertNotNull(token);
        Long userId = tokenProvider.parseRefreshToken(token);
        assertEquals(1L, userId);
    }

    @Test
    void parseAccessToken_withExpiredToken_shouldThrow() {
        JwtTokenProvider shortLived = new JwtTokenProvider(
                "test-secret-key-must-be-at-least-256-bits-long-for-hs256-algorithm", 0, 604800);
        LoginUser user = new LoginUser(1L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of());

        String token = shortLived.generateAccessToken(user);

        assertThrows(ExpiredJwtException.class, () -> shortLived.parseAccessToken(token));
    }

    @Test
    void parseAccessToken_withInvalidSignature_shouldThrow() {
        LoginUser user = new LoginUser(1L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of());
        String token = tokenProvider.generateAccessToken(user);

        JwtTokenProvider otherProvider = new JwtTokenProvider(
                "another-secret-key-must-be-at-least-256-bits-long-for-hs256-algorithm", 7200, 604800);

        assertThrows(io.jsonwebtoken.JwtException.class, () -> otherProvider.parseAccessToken(token));
    }

    @Test
    void extractJti_shouldReturnTokenId() {
        LoginUser user = new LoginUser(1L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of());

        String token = tokenProvider.generateAccessToken(user);

        String jti = tokenProvider.extractJti(token);
        assertNotNull(jti);
    }

    @Test
    void parseAccessToken_withRefreshToken_shouldThrow() {
        // 防御 token 类型混淆：refresh token 不得用于访问受保护接口
        LoginUser user = new LoginUser(1L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of());
        String refreshToken = tokenProvider.generateRefreshToken(user);

        assertThrows(io.jsonwebtoken.JwtException.class,
                () -> tokenProvider.parseAccessToken(refreshToken));
    }

    @Test
    void parseRefreshToken_withAccessToken_shouldThrow() {
        // 防御 token 类型混淆：access token 不得用于刷新
        LoginUser user = new LoginUser(1L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of());
        String accessToken = tokenProvider.generateAccessToken(user);

        assertThrows(io.jsonwebtoken.JwtException.class,
                () -> tokenProvider.parseRefreshToken(accessToken));
    }
}
