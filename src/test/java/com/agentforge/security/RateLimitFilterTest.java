package com.agentforge.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RateLimitFilterTest {

    @Mock
    private HttpServletRequest request;
    @Mock
    private HttpServletResponse response;
    @Mock
    private FilterChain chain;

    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        // 容量 2，60 秒填充；登录容量 2，60 秒填充
        filter = new RateLimitFilter(2, 60, 2, 60);
    }

    /**
     * 准备 response.getWriter() mock，返回真实可写入的 StringWriter，
     * 避免 NullPointerException 影响限流响应体写入路径。
     */
    private void stubWriter() throws Exception {
        StringWriter sw = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(sw));
    }

    @Test
    void underLimit_shouldPassThrough() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/v1/agents");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");

        filter.doFilterInternal(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(response, never()).setStatus(429);
    }

    @Test
    void overLimit_shouldReturn429() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/v1/agents");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        stubWriter();

        filter.doFilterInternal(request, response, chain);
        filter.doFilterInternal(request, response, chain);
        filter.doFilterInternal(request, response, chain);

        verify(response).setStatus(429);
    }

    @Test
    void loginEndpoint_shouldUseStricterLimit() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/v1/auth/login");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        stubWriter();

        filter.doFilterInternal(request, response, chain);
        filter.doFilterInternal(request, response, chain);
        filter.doFilterInternal(request, response, chain);

        verify(response).setStatus(429);
    }

    @Test
    void healthEndpoint_shouldSkipRateLimit() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/v1/health");

        filter.doFilterInternal(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void differentClients_shouldHaveIndependentBuckets() throws Exception {
        // 同一 URI 不同客户端 IP 不应共享限流桶
        when(request.getRequestURI()).thenReturn("/api/v1/agents");

        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        filter.doFilterInternal(request, response, chain);
        filter.doFilterInternal(request, response, chain);

        when(request.getRemoteAddr()).thenReturn("192.168.1.1");
        filter.doFilterInternal(request, response, chain);

        // 127.0.0.1 已用完 2 次，但 192.168.1.1 是新客户端，应该放行
        verify(chain, times(3)).doFilter(request, response);
        verify(response, never()).setStatus(429);
    }

    @Test
    void loopbackWithRealIpHeader_shouldRateLimitPerRealIp() throws Exception {
        // 反向代理场景：remoteAddr 为回环，真实客户端 IP 在 X-Real-IP 头中
        when(request.getRequestURI()).thenReturn("/api/v1/agents");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");

        // 用户 A（X-Real-IP: 203.0.113.10）用完 2 次额度
        when(request.getHeader("X-Real-IP")).thenReturn("203.0.113.10");
        filter.doFilterInternal(request, response, chain);
        filter.doFilterInternal(request, response, chain);

        // 用户 B（不同 X-Real-IP）不应共享用户 A 的桶
        when(request.getHeader("X-Real-IP")).thenReturn("203.0.113.11");
        filter.doFilterInternal(request, response, chain);

        verify(chain, times(3)).doFilter(request, response);
        verify(response, never()).setStatus(429);
    }

    @Test
    void directConnection_shouldIgnoreForgedRealIpHeader() throws Exception {
        // 非回环直连（未经反向代理）时，每次请求换一个伪造的 X-Real-IP
        // 仍应按真实 remoteAddr 共享同一个桶（否则轮换伪造头即可绕过限流）。
        // lenient：正确实现下非回环分支根本不读该头。
        lenient().when(request.getHeader("X-Real-IP"))
                .thenReturn("1.2.3.4", "5.6.7.8", "9.9.9.9");
        when(request.getRequestURI()).thenReturn("/api/v1/agents");
        when(request.getRemoteAddr()).thenReturn("192.168.1.1");
        stubWriter();

        filter.doFilterInternal(request, response, chain);
        filter.doFilterInternal(request, response, chain);
        filter.doFilterInternal(request, response, chain);

        verify(response).setStatus(429);
    }
}
