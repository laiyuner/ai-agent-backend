package com.agentforge.ws.config;

import com.agentforge.run.mapper.WorkflowRunMapper;
import com.agentforge.ws.auth.JwtHandshakeInterceptor;
import com.agentforge.ws.handler.WebSocketEventHandler;
import com.agentforge.ws.handler.WorkflowWebSocketHandler;
import com.agentforge.ws.redis.RedisMessageListener;
import com.agentforge.ws.redis.WebSocketEventPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.List;

/**
 * WebSocket 配置类。
 *
 * <p>核心职责：
 * <ul>
 *   <li>注册 WebSocket 端点 {@code /ws/v1/runs/{runId}}</li>
 *   <li>绑定 JwtHandshakeInterceptor（握手鉴权）</li>
 *   <li>创建 WorkflowWebSocketHandler Bean</li>
 *   <li>配置 Redis Pub/Sub 监听器（订阅 ws:channel）</li>
 * </ul>
 *
 * <p>使用 Spring WebSocket 原生模式（不用 STOMP）：
 * <ul>
 *   <li>更轻量，不依赖额外消息协议</li>
 *   <li>直接处理 TextMessage，JSON 序列化/反序列化由应用层控制</li>
 *   <li>适合自定义事件类型和补发逻辑</li>
 * </ul>
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    /**
     * WebSocket 端点 URL 模式。
     * <p>{runId} 是路径变量，由 WorkflowWebSocketHandler 从 URI 解析。
     */
    private static final String WS_ENDPOINT = "/ws/v1/runs/{runId}";

    /**
     * JWT 握手鉴权拦截器。
     */
    private final JwtHandshakeInterceptor jwtHandshakeInterceptor;

    /**
     * WebSocket 订阅事件处理器。
     */
    private final WebSocketEventHandler eventHandler;

    /**
     * WebSocket 事件发布器。
     */
    private final WebSocketEventPublisher eventPublisher;

    /**
     * JSON 序列化器。
     */
    private final ObjectMapper objectMapper;

    /**
     * 工作流执行记录 Mapper。
     */
    private final WorkflowRunMapper workflowRunMapper;

    /**
     * Redis 消息监听器。
     */
    private final RedisMessageListener redisMessageListener;

    /**
     * WebSocket 握手允许的 Origin 白名单（复用 agentforge.cors.origins，与 REST CORS 同一份配置）。
     */
    private final List<String> allowedOrigins;

    /**
     * 构造器注入。
     */
    public WebSocketConfig(JwtHandshakeInterceptor jwtHandshakeInterceptor,
                           WebSocketEventHandler eventHandler,
                           WebSocketEventPublisher eventPublisher,
                           ObjectMapper objectMapper,
                           WorkflowRunMapper workflowRunMapper,
                           RedisMessageListener redisMessageListener,
                           @Value("${agentforge.cors.origins:http://localhost:3000,http://127.0.0.1:3000}") String corsOrigins) {
        this.jwtHandshakeInterceptor = jwtHandshakeInterceptor;
        this.eventHandler = eventHandler;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.workflowRunMapper = workflowRunMapper;
        this.redisMessageListener = redisMessageListener;
        this.allowedOrigins = List.of(corsOrigins.split(","));
    }

    /**
     * 注册 WebSocket 处理器。
     *
     * <p>配置：
     * <ul>
     *   <li>端点：{@code /ws/v1/runs/{runId}}</li>
     *   <li>拦截器：JwtHandshakeInterceptor（握手鉴权）</li>
     *   <li>跨域：复用 agentforge.cors.origins 白名单（生产环境通过 CORS_ORIGINS 环境变量注入实际域名，
     *       未设置会导致非白名单来源的握手被 403 拒绝）</li>
     * </ul>
     *
     * @param registry WebSocket 处理器注册器
     */
    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(workflowWebSocketHandler(), WS_ENDPOINT)
                .addInterceptors(jwtHandshakeInterceptor)
                .setAllowedOrigins(allowedOrigins.toArray(new String[0]));
    }

    /**
     * 创建 WorkflowWebSocketHandler Bean。
     *
     * <p>手动创建 Bean 而非用 @Component，因为 WorkflowWebSocketHandler 需要多参数构造，
     * 显式 @Bean 更清晰。
     *
     * @return WorkflowWebSocketHandler 实例
     */
    @Bean
    public WorkflowWebSocketHandler workflowWebSocketHandler() {
        return new WorkflowWebSocketHandler(
                eventHandler,
                eventPublisher,
                objectMapper,
                workflowRunMapper
        );
    }

    /**
     * 配置 Redis Pub/Sub 监听器容器。
     *
     * <p>注册 {@link RedisMessageListener} 到 {@link WebSocketEventPublisher#WS_CHANNEL} 频道。
     * 所有通过 Pub/Sub 广播的事件都会被监听器接收，转发给 {@link WebSocketEventHandler#broadcast}。
     *
     * <p>多实例部署时，每个实例都订阅同一 channel，事件广播到所有实例，
     * 每个实例只推送给自己实例上的订阅会话。
     *
     * @param connectionFactory Redis 连接工厂
     * @return RedisMessageListenerContainer 实例
     */
    @Bean
    public RedisMessageListenerContainer redisMessageListenerContainer(
            RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(redisMessageListener,
                new ChannelTopic(WebSocketEventPublisher.WS_CHANNEL));
        return container;
    }
}
