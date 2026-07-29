package com.agentforge.security;

import com.agentforge.common.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * JwtAuthFilter 单元测试
 * 验证 token 提取、黑名单检查、SecurityContext 设置、错误响应
 */
class JwtAuthFilterTest {

    private JwtTokenProvider tokenProvider;
    private StringRedisTemplate redisTemplate;
    private JwtAuthFilter filter;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() {
        tokenProvider = mock(JwtTokenProvider.class);
        redisTemplate = mock(StringRedisTemplate.class);
        filterChain = mock(FilterChain.class);
        filter = new JwtAuthFilter(tokenProvider, redisTemplate, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void doFilter_noToken_shouldContinueAndNotSetAuthentication() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_validToken_shouldSetAuthenticationAndContinue() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        LoginUser loginUser = new LoginUser(1L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of("agent:read"));
        when(tokenProvider.extractJti("valid-token")).thenReturn("jti-123");
        when(redisTemplate.hasKey("jwt:blacklist:access:jti-123")).thenReturn(false);
        when(tokenProvider.parseAccessToken("valid-token")).thenReturn(loginUser);

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(loginUser, SecurityContextHolder.getContext().getAuthentication().getPrincipal());
    }

    @Test
    void doFilter_revokedToken_shouldReturn401WithTokenRevokedCode() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        request.addHeader("Authorization", "Bearer revoked-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(tokenProvider.extractJti("revoked-token")).thenReturn("jti-revoked");
        when(redisTemplate.hasKey("jwt:blacklist:access:jti-revoked")).thenReturn(true);

        filter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains(String.valueOf(ErrorCode.TOKEN_REVOKED.getCode())));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void doFilter_expiredToken_shouldReturn401WithTokenExpiredCode() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        request.addHeader("Authorization", "Bearer expired-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(tokenProvider.extractJti("expired-token")).thenReturn("jti-expired");
        when(redisTemplate.hasKey("jwt:blacklist:access:jti-expired")).thenReturn(false);
        when(tokenProvider.parseAccessToken("expired-token"))
                .thenThrow(new io.jsonwebtoken.ExpiredJwtException(null, null, "expired"));

        filter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains(String.valueOf(ErrorCode.TOKEN_EXPIRED.getCode())));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void doFilter_invalidToken_shouldReturn401WithTokenInvalidCode() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        request.addHeader("Authorization", "Bearer invalid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(tokenProvider.extractJti("invalid-token")).thenReturn("jti-invalid");
        when(redisTemplate.hasKey("jwt:blacklist:access:jti-invalid")).thenReturn(false);
        when(tokenProvider.parseAccessToken("invalid-token"))
                .thenThrow(new io.jsonwebtoken.JwtException("bad signature"));

        filter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains(String.valueOf(ErrorCode.TOKEN_INVALID.getCode())));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void doFilter_malformedAuthorizationHeader_shouldContinueWithoutAuthentication() throws Exception {
        // 非 Bearer 前缀的 header 应被忽略，直接放行
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        request.addHeader("Authorization", "Basic sometoken");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
