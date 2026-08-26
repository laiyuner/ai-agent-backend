package com.agentforge.security;

import com.agentforge.config.RateLimitConfig;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 接口限流过滤器，基于 Bucket4j 令牌桶算法。
 *
 * <p>限流维度：客户端 IP + 请求 URI。
 * 同一客户端对同一接口的请求共享一个桶；不同接口或不同客户端相互独立。
 *
 * <p>桶策略：
 * <ul>
 *   <li>普通接口：default-capacity 个令牌 / default-refill-seconds 秒</li>
 *   <li>/api/v1/auth/login：login-capacity 个令牌 / login-refill-seconds 秒（更严格）</li>
 *   <li>/api/v1/health 和 /actuator/**：跳过限流，确保监控探针永远可达</li>
 * </ul>
 *
 * <p>触发限流时返回 HTTP 429，响应体：
 * <pre>{"code":5004,"message":"请求过于频繁，请稍后再试"}</pre>
 *
 * <p>注意：
 * <ul>
 *   <li>内存存储桶——单机限流，重启后清零。多实例部署需切换为分布式存储。</li>
 *   <li>桶数量随客户端 IP 增长而增长，未来可能需要 LRU 淘汰策略。</li>
 *   <li>客户端 IP 取 remoteAddr；仅当 remoteAddr 为回环地址（请求来自同机反向代理）时
 *       才信任 Nginx 覆盖写入的 X-Real-IP。不用 X-Forwarded-For：其首位值可被客户端伪造，
 *       轮换伪造 IP 即可绕过限流。</li>
 * </ul>
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final String RATE_LIMITED_RESPONSE_BODY =
            "{\"code\":5004,\"message\":\"请求过于频繁，请稍后再试\"}";

    /** 普通接口桶缓存：key = "ip:uri" */
    private final Map<String, Bucket> defaultBuckets = new ConcurrentHashMap<>();
    /** 登录接口桶缓存：key = "ip:uri" */
    private final Map<String, Bucket> loginBuckets = new ConcurrentHashMap<>();

    private final int defaultCapacity;
    private final int defaultRefillSeconds;
    private final int loginCapacity;
    private final int loginRefillSeconds;

    /**
     * 测试用直接构造器，绕过 Spring 配置注入。
     *
     * <p>生产环境通过 {@link RateLimitConfig#rateLimitFilter()} 注入。
     */
    public RateLimitFilter(int defaultCapacity, int defaultRefillSeconds,
                           int loginCapacity, int loginRefillSeconds) {
        this.defaultCapacity = defaultCapacity;
        this.defaultRefillSeconds = defaultRefillSeconds;
        this.loginCapacity = loginCapacity;
        this.loginRefillSeconds = loginRefillSeconds;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                     HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {
        String uri = request.getRequestURI();

        // 健康检查和 actuator 端点不限流，确保监控探针永远可达
        if (uri.equals("/api/v1/health") || uri.startsWith("/actuator")) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientId = resolveClientIp(request);
        String key = clientId + ":" + uri;

        Bucket bucket;
        if (uri.equals("/api/v1/auth/login")) {
            bucket = loginBuckets.computeIfAbsent(key,
                    k -> createBucket(loginCapacity, loginRefillSeconds));
        } else {
            bucket = defaultBuckets.computeIfAbsent(key,
                    k -> createBucket(defaultCapacity, defaultRefillSeconds));
        }

        if (bucket.tryConsume(1)) {
            filterChain.doFilter(request, response);
        } else {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write(RATE_LIMITED_RESPONSE_BODY);
        }
    }

    /**
     * 解析限流用的客户端真实 IP。
     *
     * <p>反向代理部署时所有请求的 remoteAddr 都是 127.0.0.1，若直接使用会导致
     * 全体用户共享限流桶（登录接口全局 5 次/分钟，互相挤兑出 429）。
     *
     * <p>仅当请求确实来自本机反向代理（remoteAddr 为回环地址）时，才信任
     * Nginx 覆盖写入的 X-Real-IP 头（其值为 TCP 对端地址，客户端无法伪造）；
     * 否则回退 remoteAddr，防止绕过代理直连时伪造头绕过限流。
     */
    private String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (isLoopback(remoteAddr)) {
            String realIp = request.getHeader("X-Real-IP");
            if (realIp != null && !realIp.isBlank()) {
                return realIp.trim();
            }
        }
        return remoteAddr;
    }

    /**
     * 判断地址是否为本机回环地址（IPv4 / IPv6 缩写与全写形式）。
     */
    private boolean isLoopback(String addr) {
        return "127.0.0.1".equals(addr)
                || "::1".equals(addr)
                || "0:0:0:0:0:0:0:1".equals(addr);
    }

    /**
     * 构造一个固定容量、固定周期填充的令牌桶。
     *
     * <p>使用 {@link Refill#intervally(int, Duration)}：每 refillSeconds 秒一次性补充 capacity 个令牌，
     * 而非贪婪式连续补充。这样能严格限制「每分钟最多 N 次」，符合外部 API 限流语义。
     */
    private Bucket createBucket(int capacity, int refillSeconds) {
        Bandwidth limit = Bandwidth.classic(capacity, Refill.intervally(capacity, Duration.ofSeconds(refillSeconds)));
        return Bucket.builder().addLimit(limit).build();
    }
}
