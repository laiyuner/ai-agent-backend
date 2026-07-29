package com.agentforge.ws.auth;

import com.agentforge.security.JwtTokenProvider;
import com.agentforge.security.LoginUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

/**
 * WebSocket 握手鉴权拦截器（基于 JWT）。
 *
 * <p>核心职责：
 * <ul>
 *   <li>在 WebSocket 握手阶段（HTTP 升级请求）验证 JWT</li>
 *   <li>验证通过：把 userId、username 写入握手 attributes，供后续 Handler 使用</li>
 *   <li>验证失败：返回 HTTP 401，拒绝握手（前端 onclose 据此判断认证失败）</li>
 * </ul>
 *
 * <p>为何不用标准 JwtAuthFilter？
 * <ul>
 *   <li>WebSocket 握手是 HTTP 升级请求，会经过 SecurityFilterChain</li>
 *   <li>SecurityConfig 已放行 /ws/v1/**（permitAll），JwtAuthFilter 不会拦截</li>
 *   <li>但 WebSocket 升级后的帧不再走 FilterChain，需在握手阶段单独鉴权</li>
 *   <li>前端 WebSocket API 不支持自定义 header，token 只能从 query param 传递</li>
 * </ul>
 *
 * <p>token 提取顺序：
 * <ol>
 *   <li>query param {@code token}（前端 WebSocket 标准方式）</li>
 *   <li>header {@code Authorization: Bearer {token}}（备用，部分客户端支持）</li>
 * </ol>
 *
 * <p>黑名单校验：
 * <ul>
 *   <li>用 {@code JwtAuthFilter.ACCESS_BLACKLIST_PREFIX} 同样的 key 前缀</li>
 *   <li>保证 HTTP 请求和 WebSocket 握手共用同一套黑名单</li>
 * </ul>
 */
@Slf4j
@Component
public class JwtHandshakeInterceptor implements HandshakeInterceptor {

    /**
     * Access token 黑名单 key 前缀（与 JwtAuthFilter 保持一致）。
     */
    private static final String ACCESS_BLACKLIST_PREFIX = "jwt:blacklist:access:";

    /**
     * query param 中 token 的参数名。
     */
    private static final String TOKEN_PARAM = "token";

    /**
     * Authorization header 前缀。
     */
    private static final String BEARER_PREFIX = "Bearer ";

    /**
     * JWT token 提供者。
     */
    private final JwtTokenProvider tokenProvider;

    /**
     * Redis 操作模板（用于黑名单查询）。
     */
    private final StringRedisTemplate redisTemplate;

    /**
     * 构造器注入。
     *
     * @param tokenProvider JWT token 提供者
     * @param redisTemplate Redis 操作模板
     */
    public JwtHandshakeInterceptor(JwtTokenProvider tokenProvider,
                                    StringRedisTemplate redisTemplate) {
        this.tokenProvider = tokenProvider;
        this.redisTemplate = redisTemplate;
    }

    /**
     * 握手前：验证 JWT。
     *
     * <p>处理流程：
     * <ol>
     *   <li>从 query param 或 header 提取 token</li>
     *   <li>解析 token 获取 LoginUser</li>
     *   <li>校验黑名单（Redis）</li>
     *   <li>把 userId、username 写入 attributes</li>
     *   <li>返回 true 握手成功；返回 false 握手失败（响应 401）</li>
     * </ol>
     *
     * @param request       服务器 HTTP 请求
     * @param response      服务器 HTTP 响应
     * @param wsHandler     WebSocket 处理器
     * @param attributes    握手属性（写入后传递给 WebSocketHandler）
     * @return true 允许握手；false 拒绝握手
     */
    @Override
    public boolean beforeHandshake(ServerHttpRequest request,
                                    ServerHttpResponse response,
                                    WebSocketHandler wsHandler,
                                    Map<String, Object> attributes) {
        try {
            // 提取 token
            String token = extractToken(request);
            if (token == null) {
                log.warn("WebSocket 握手失败：缺少 token");
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }

            // 校验黑名单
            if (isTokenRevoked(token)) {
                log.warn("WebSocket 握手失败：token 已被撤销");
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }

            // 解析 token
            LoginUser loginUser = tokenProvider.parseAccessToken(token);

            // 把用户信息写入 attributes（供 WorkflowWebSocketHandler 使用）
            attributes.put("userId", loginUser.getUserId());
            attributes.put("username", loginUser.getUsername());

            log.debug("WebSocket 握手成功：userId={}, username={}",
                    loginUser.getUserId(), loginUser.getUsername());
            return true;

        } catch (Exception e) {
            log.warn("WebSocket 握手失败：{}", e.getMessage());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    /**
     * 握手后：空实现。
     *
     * <p>无需处理，所有逻辑在 beforeHandshake 完成。
     */
    @Override
    public void afterHandshake(ServerHttpRequest request,
                                ServerHttpResponse response,
                                WebSocketHandler wsHandler,
                                Exception exception) {
        // 空实现
    }

    /**
     * 从请求中提取 JWT token。
     *
     * <p>提取顺序：query param {@code token} → header {@code Authorization: Bearer {token}}。
     *
     * @param request 服务器 HTTP 请求
     * @return JWT token；未找到返回 null
     */
    private String extractToken(ServerHttpRequest request) {
        // 1. 优先从 query param 提取（前端 WebSocket API 标准方式）
        if (request instanceof ServletServerHttpRequest servletRequest) {
            HttpServletRequest httpServletRequest = servletRequest.getServletRequest();
            String token = httpServletRequest.getParameter(TOKEN_PARAM);
            if (token != null && !token.isBlank()) {
                return token;
            }

            // 2. 从 Authorization header 提取（备用）
            String authHeader = httpServletRequest.getHeader("Authorization");
            if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
                return authHeader.substring(BEARER_PREFIX.length());
            }
        }
        return null;
    }

    /**
     * 检查 token 是否已被撤销（在黑名单中）。
     *
     * <p>用与 JwtAuthFilter 相同的 key 前缀，保证 HTTP 请求和 WebSocket 握手共用同一套黑名单。
     *
     * @param token JWT access token
     * @return true 已撤销；false 未撤销
     */
    private boolean isTokenRevoked(String token) {
        try {
            String jti = tokenProvider.extractJti(token);
            Boolean exists = redisTemplate.hasKey(ACCESS_BLACKLIST_PREFIX + jti);
            return Boolean.TRUE.equals(exists);
        } catch (Exception e) {
            // token 无效（无法提取 jti），不算"已撤销"，让后续 parseAccessToken 报错
            return false;
        }
    }
}
