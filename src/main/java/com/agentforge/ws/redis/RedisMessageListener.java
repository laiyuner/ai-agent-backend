package com.agentforge.ws.redis;

import com.agentforge.ws.dto.WebSocketEvent;
import com.agentforge.ws.handler.WebSocketEventHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Redis Pub/Sub 消息监听器（订阅 ws:channel 频道）。
 *
 * <p>核心职责：
 * <ul>
 *   <li>订阅 Redis Pub/Sub channel {@link WebSocketEventPublisher#WS_CHANNEL}</li>
 *   <li>收到消息后反序列化为 {@link WebSocketEvent}</li>
 *   <li>调用 {@link WebSocketEventHandler#broadcast} 推送给订阅该 runId 的所有 WebSocket 会话</li>
 * </ul>
 *
 * <p>多实例部署场景：
 * <ul>
 *   <li>每个 Java 后端实例都订阅 ws:channel</li>
 *   <li>任一实例发布事件后，所有实例都收到</li>
 *   <li>每个实例只推送给自己实例上的订阅会话（跨实例订阅者通过各自实例推送）</li>
 * </ul>
 *
 * <p>注册方式：通过 {@code WebSocketConfig} 注册到 {@code RedisMessageListenerContainer}。
 */
@Slf4j
@Component
public class RedisMessageListener implements MessageListener {

    /**
     * JSON 序列化/反序列化器。
     */
    private final ObjectMapper objectMapper;

    /**
     * WebSocket 事件处理器（用于广播给订阅会话）。
     */
    private final WebSocketEventHandler eventHandler;

    /**
     * 构造器注入。
     *
     * @param objectMapper JSON 序列化器
     * @param eventHandler WebSocket 事件处理器
     */
    public RedisMessageListener(ObjectMapper objectMapper, WebSocketEventHandler eventHandler) {
        this.objectMapper = objectMapper;
        this.eventHandler = eventHandler;
    }

    /**
     * 处理 Redis Pub/Sub 收到的消息。
     *
     * <p>处理流程：
     * <ol>
     *   <li>把 message body（byte[]）转为 UTF-8 字符串</li>
     *   <li>反序列化为 {@link WebSocketEvent}</li>
     *   <li>调用 {@link WebSocketEventHandler#broadcast} 推送给订阅该 runId 的会话</li>
     * </ol>
     *
     * <p>错误处理：
     * <ul>
     *   <li>反序列化失败：记录错误日志，不推送（避免推送垃圾数据）</li>
     *   <li>broadcast 失败：由 eventHandler 内部处理，不影响 listener</li>
     * </ul>
     *
     * @param message Redis 消息（body 是事件 JSON 字符串的 UTF-8 字节）
     * @param pattern 订阅模式（这里用精确 channel，pattern 等于 channel 名）
     */
    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            // 必须显式指定 UTF-8 解码：StringRedisTemplate 用 UTF-8 编码发送到 Pub/Sub，
            // 但 new String(byte[]) 在 Windows 上用 JVM 默认编码（GBK）解码，导致中文乱码
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            WebSocketEvent event = objectMapper.readValue(json, WebSocketEvent.class);

            if (event.getRunId() == null) {
                log.warn("Redis 消息缺少 runId：{}", json);
                return;
            }

            log.debug("收到 Redis Pub/Sub 消息：runId={}, seq={}, type={}",
                    event.getRunId(), event.getEventSeq(), event.getEventType());

            // 广播给订阅该 runId 的所有 WebSocket 会话
            eventHandler.broadcast(event.getRunId(), event);

        } catch (Exception e) {
            log.error("处理 Redis Pub/Sub 消息失败：body={}",
                    new String(message.getBody(), StandardCharsets.UTF_8), e);
        }
    }
}
