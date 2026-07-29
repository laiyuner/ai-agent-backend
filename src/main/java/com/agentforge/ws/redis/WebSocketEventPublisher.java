package com.agentforge.ws.redis;

import com.agentforge.ws.dto.WebSocketEvent;
import com.agentforge.ws.dto.WebSocketEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * WebSocket 事件发布器（写入 Redis List 缓存 + Pub/Sub 广播）。
 *
 * <p>核心职责：
 * <ul>
 *   <li>为事件分配单调递增的序列号（{@link EventSeqGenerator#nextSeq}）</li>
 *   <li>设置事件时间戳（{@link OffsetDateTime#now()}）</li>
 *   <li>把事件 JSON 序列化后写入 Redis List（用于断线重连补发）</li>
 *   <li>把事件 JSON 通过 Redis Pub/Sub 广播（用于实时推送给订阅者）</li>
 *   <li>对 List 做 trim，只保留最近 N 条（防止内存爆炸）</li>
 * </ul>
 *
 * <p>Redis 数据结构：
 * <ul>
 *   <li>List key：{@code ws:events:{runId}} - 存储事件 JSON 字符串列表（最近 N 条）</li>
 *   <li>Pub/Sub channel：{@code ws:channel} - 所有 runId 的事件都广播到同一 channel</li>
 * </ul>
 *
 * <p>一致性策略：
 * <ul>
 *   <li>先写 List（持久化），再 Pub/Sub（通知）</li>
 *   <li>即使 Pub/Sub 失败，List 有数据，断线重连可补</li>
 *   <li>List 是"事件源"，Pub/Sub 是"实时通知"</li>
 * </ul>
 */
@Slf4j
@Component
public class WebSocketEventPublisher {

    /**
     * 事件缓存 List key 前缀：ws:events:{runId}。
     */
    private static final String EVENTS_LIST_KEY_PREFIX = "ws:events:";

    /**
     * Pub/Sub channel 名称：所有 runId 的事件都广播到这个 channel。
     * <p>Listener 收到后根据 event.runId 路由到对应订阅者。
     */
    public static final String WS_CHANNEL = "ws:channel";

    /**
     * Redis 操作模板。
     */
    private final StringRedisTemplate redisTemplate;

    /**
     * JSON 序列化器。
     */
    private final ObjectMapper objectMapper;

    /**
     * 事件序列号生成器。
     */
    private final EventSeqGenerator seqGenerator;

    /**
     * 事件缓存大小（List trim 的保留条数，从尾部保留最近 N 条）。
     */
    private final int eventCacheSize;

    /**
     * 构造器注入。
     *
     * @param redisTemplate   Redis 操作模板
     * @param objectMapper    JSON 序列化器
     * @param seqGenerator    序列号生成器
     * @param eventCacheSize  事件缓存大小（默认 1000）
     */
    public WebSocketEventPublisher(StringRedisTemplate redisTemplate,
                                    ObjectMapper objectMapper,
                                    EventSeqGenerator seqGenerator,
                                    @Value("${agentforge.ws.event-cache-size:1000}") int eventCacheSize) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.seqGenerator = seqGenerator;
        this.eventCacheSize = eventCacheSize;
    }

    /**
     * 发布事件到 Redis（List 缓存 + Pub/Sub 广播）。
     *
     * <p>处理流程：
     * <ol>
     *   <li>分配序列号（{@link EventSeqGenerator#nextSeq}）</li>
     *   <li>设置时间戳（当前时间）</li>
     *   <li>序列化为 JSON</li>
     *   <li>写入 Redis List（rightPush）</li>
     *   <li>trim List 到 eventCacheSize 条</li>
     *   <li>Pub/Sub 广播到 ws:channel</li>
     * </ol>
     *
     * <p>错误处理：
     * <ul>
     *   <li>序列化失败：记录错误日志，不发布（避免发布垃圾数据）</li>
     *   <li>Redis 操作失败：记录错误日志，不抛异常（事件发布是 fire-and-forget，不影响主流程）</li>
     * </ul>
     *
     * @param event 待发布的事件（eventSeq 和 timestamp 可为 null，会自动填充）
     */
    public void publish(WebSocketEvent event) {
        if (event == null || event.getRunId() == null || event.getEventType() == null) {
            log.warn("发布事件参数无效：event={}", event);
            return;
        }

        Long runId = event.getRunId();

        try {
            // 1. 分配序列号
            Long seq = seqGenerator.nextSeq(runId);
            event.setEventSeq(seq);

            // 2. 设置时间戳（如果未设置）
            if (event.getTimestamp() == null) {
                event.setTimestamp(OffsetDateTime.now());
            }

            // 3. 序列化为 JSON
            String json = objectMapper.writeValueAsString(event);

            // 4. 写入 Redis List
            String listKey = EVENTS_LIST_KEY_PREFIX + runId;
            redisTemplate.opsForList().rightPush(listKey, json);

            // 5. trim List（只保留最近 eventCacheSize 条）
            // ltrim(key, start, end)：保留 [start, end] 范围内的元素
            // -eventCacheSize 表示从尾部倒数第 N 个，-1 表示最后一个元素
            redisTemplate.opsForList().trim(listKey, -eventCacheSize, -1);

            // 6. Pub/Sub 广播
            redisTemplate.convertAndSend(WS_CHANNEL, json);

            log.debug("WebSocket 事件已发布：runId={}, seq={}, type={}",
                    runId, seq, event.getEventType());

        } catch (Exception e) {
            // 事件发布失败不影响主流程，只记录日志
            log.error("WebSocket 事件发布失败：runId={}, event={}", runId, event, e);
        }
    }

    /**
     * 便捷方法：构建并发布事件。
     *
     * @param eventType 事件类型
     * @param runId     工作流执行记录 ID
     * @param nodeKey   节点标识（工作流级事件传 null）
     * @param payload   事件 payload
     */
    public void publishEvent(WebSocketEventType eventType, Long runId,
                              String nodeKey, Map<String, Object> payload) {
        WebSocketEvent event = WebSocketEvent.of(eventType, runId, nodeKey, payload);
        publish(event);
    }

    /**
     * 获取指定 runId 的缓存事件列表（用于断线重连补发）。
     *
     * <p>从 Redis List 读取所有缓存的事件 JSON，反序列化为 WebSocketEvent 列表。
     *
     * @param runId 工作流执行记录 ID
     * @return 事件列表（按 seq 升序）；runId 不存在或无缓存返回空列表
     */
    public List<WebSocketEvent> getCachedEvents(Long runId) {
        String listKey = EVENTS_LIST_KEY_PREFIX + runId;
        List<String> jsonList = redisTemplate.opsForList().range(listKey, 0, -1);

        if (jsonList == null || jsonList.isEmpty()) {
            return List.of();
        }

        return jsonList.stream()
                .map(this::deserializeEvent)
                .filter(event -> event != null)
                .toList();
    }

    /**
     * 补发缺失事件（用于断线重连）。
     *
     * <p>从缓存中读取 eventSeq > lastEventSeq 的所有事件。
     *
     * @param runId        工作流执行记录 ID
     * @param lastEventSeq 客户端最后收到的事件序列号
     * @return 缺失事件列表（按 seq 升序）
     */
    public List<WebSocketEvent> getMissingEvents(Long runId, Long lastEventSeq) {
        List<WebSocketEvent> cached = getCachedEvents(runId);
        if (lastEventSeq == null) {
            return cached;
        }
        return cached.stream()
                .filter(event -> event.getEventSeq() != null && event.getEventSeq() > lastEventSeq)
                .toList();
    }

    /**
     * 清理指定 runId 的事件缓存（用于测试或 runId 完成后清理）。
     *
     * @param runId 工作流执行记录 ID
     */
    public void clearCache(Long runId) {
        String listKey = EVENTS_LIST_KEY_PREFIX + runId;
        redisTemplate.delete(listKey);
        seqGenerator.clearSeq(runId);
    }

    /**
     * 反序列化事件 JSON（处理异常，返回 null 表示失败）。
     *
     * @param json 事件 JSON 字符串
     * @return WebSocketEvent 实例；反序列化失败返回 null
     */
    private WebSocketEvent deserializeEvent(String json) {
        try {
            return objectMapper.readValue(json, WebSocketEvent.class);
        } catch (Exception e) {
            log.warn("事件反序列化失败：json={}", json, e);
            return null;
        }
    }
}
