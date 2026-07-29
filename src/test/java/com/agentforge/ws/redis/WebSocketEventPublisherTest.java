package com.agentforge.ws.redis;

import com.agentforge.ws.dto.WebSocketEvent;
import com.agentforge.ws.dto.WebSocketEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * WebSocketEventPublisher 单元测试。
 *
 * <p>测试覆盖：
 * <ul>
 *   <li>publish：发布事件后分配序列号、写入 List、Pub/Sub 广播</li>
 *   <li>publishEvent：便捷方法</li>
 *   <li>getCachedEvents：从 List 读取缓存事件</li>
 *   <li>getMissingEvents：过滤 eventSeq > lastEventSeq 的事件</li>
 *   <li>clearCache：清理 List 和序列号</li>
 *   <li>null/无效参数安全处理</li>
 *   <li>Redis 异常不影响主流程（fire-and-forget）</li>
 * </ul>
 *
 * <p>StringRedisTemplate 和 EventSeqGenerator 用 Mockito mock，不依赖真实 Redis。
 */
@DisplayName("WebSocketEventPublisher 单元测试")
class WebSocketEventPublisherTest {

    private WebSocketEventPublisher publisher;
    private StringRedisTemplate redisTemplate;
    private ObjectMapper objectMapper;
    private EventSeqGenerator seqGenerator;
    private ListOperations<String, String> listOperations;
    private ValueOperations<String, String> valueOperations;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules();
        seqGenerator = mock(EventSeqGenerator.class);
        listOperations = mock(ListOperations.class);
        valueOperations = mock(ValueOperations.class);

        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        publisher = new WebSocketEventPublisher(redisTemplate, objectMapper, seqGenerator, 1000);
    }

    private WebSocketEvent buildEvent(Long runId, WebSocketEventType type) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("chunk", "test");
        return WebSocketEvent.of(type, runId, "node1", payload);
    }

    @Test
    @DisplayName("publish：分配序列号、写入 List、Pub/Sub 广播")
    void publish_shouldAssignSeqAndWriteToListAndPublish() throws Exception {
        Long runId = 1001L;
        when(seqGenerator.nextSeq(runId)).thenReturn(1L);

        WebSocketEvent event = buildEvent(runId, WebSocketEventType.OUTPUT_CHUNK);
        publisher.publish(event);

        // 验证序列号被设置
        assertEquals(1L, event.getEventSeq());
        // 验证时间戳被设置
        assertNotNull(event.getTimestamp());
        // 验证写入 List
        verify(listOperations, times(1)).rightPush(eq("ws:events:" + runId), anyString());
        // 验证 trim（trim 签名为 long，Mockito 装箱为 Long，需用 Long 匹配）
        verify(listOperations, times(1)).trim(eq("ws:events:" + runId), eq(-1000L), eq(-1L));
        // 验证 Pub/Sub 广播
        verify(redisTemplate, times(1)).convertAndSend(eq(WebSocketEventPublisher.WS_CHANNEL), anyString());
    }

    @Test
    @DisplayName("publishEvent：便捷方法应正确发布事件")
    void publishEvent_shouldPublishCorrectly() {
        Long runId = 1001L;
        when(seqGenerator.nextSeq(runId)).thenReturn(5L);
        Map<String, Object> payload = new HashMap<>();
        payload.put("status", "SUCCESS");

        publisher.publishEvent(WebSocketEventType.NODE_FINISHED, runId, "node1", payload);

        verify(listOperations, times(1)).rightPush(eq("ws:events:" + runId), anyString());
        verify(redisTemplate, times(1)).convertAndSend(eq(WebSocketEventPublisher.WS_CHANNEL), anyString());
    }

    @Test
    @DisplayName("publish：null 事件不发布")
    void publish_nullEvent_shouldNotPublish() {
        publisher.publish(null);
        verifyNoInteractions(listOperations);
        verify(redisTemplate, never()).convertAndSend(anyString(), anyString());
    }

    @Test
    @DisplayName("publish：runId 为 null 不发布")
    void publish_nullRunId_shouldNotPublish() {
        WebSocketEvent event = WebSocketEvent.of(WebSocketEventType.RUN_STARTED, null, null, new HashMap<>());
        publisher.publish(event);
        verifyNoInteractions(listOperations);
        verify(redisTemplate, never()).convertAndSend(anyString(), anyString());
    }

    @Test
    @DisplayName("publish：eventType 为 null 不发布")
    void publish_nullEventType_shouldNotPublish() {
        WebSocketEvent event = new WebSocketEvent();
        event.setRunId(1001L);
        event.setEventType(null);
        publisher.publish(event);
        verifyNoInteractions(listOperations);
    }

    @Test
    @DisplayName("publish：Redis 异常不影响主流程（fire-and-forget）")
    void publish_redisException_shouldNotThrow() {
        Long runId = 1001L;
        when(seqGenerator.nextSeq(runId)).thenReturn(1L);
        doThrow(new RuntimeException("Redis connection refused"))
                .when(listOperations).rightPush(anyString(), anyString());

        WebSocketEvent event = buildEvent(runId, WebSocketEventType.OUTPUT_CHUNK);

        // 不抛异常
        assertDoesNotThrow(() -> publisher.publish(event));
    }

    @Test
    @DisplayName("publish：序列号生成器异常不影响主流程")
    void publish_seqGeneratorException_shouldNotThrow() {
        Long runId = 1001L;
        when(seqGenerator.nextSeq(runId)).thenThrow(new RuntimeException("Redis down"));

        WebSocketEvent event = buildEvent(runId, WebSocketEventType.OUTPUT_CHUNK);

        assertDoesNotThrow(() -> publisher.publish(event));
    }

    @Test
    @DisplayName("getCachedEvents：从 List 读取并反序列化事件")
    void getCachedEvents_shouldReturnDeserializedEvents() throws Exception {
        Long runId = 1001L;
        WebSocketEvent event1 = buildEvent(runId, WebSocketEventType.NODE_STARTED);
        event1.setEventSeq(1L);
        WebSocketEvent event2 = buildEvent(runId, WebSocketEventType.NODE_FINISHED);
        event2.setEventSeq(2L);

        String json1 = objectMapper.writeValueAsString(event1);
        String json2 = objectMapper.writeValueAsString(event2);

        when(listOperations.range("ws:events:" + runId, 0, -1))
                .thenReturn(List.of(json1, json2));

        List<WebSocketEvent> result = publisher.getCachedEvents(runId);

        assertEquals(2, result.size());
        assertEquals(1L, result.get(0).getEventSeq());
        assertEquals(2L, result.get(1).getEventSeq());
    }

    @Test
    @DisplayName("getCachedEvents：List 为空返回空列表")
    void getCachedEvents_emptyList_shouldReturnEmpty() {
        Long runId = 1001L;
        when(listOperations.range(anyString(), eq(0L), eq(-1L))).thenReturn(List.of());

        List<WebSocketEvent> result = publisher.getCachedEvents(runId);

        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("getCachedEvents：List 为 null 返回空列表")
    void getCachedEvents_nullList_shouldReturnEmpty() {
        Long runId = 1001L;
        when(listOperations.range(anyString(), eq(0L), eq(-1L))).thenReturn(null);

        List<WebSocketEvent> result = publisher.getCachedEvents(runId);

        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("getCachedEvents：反序列化失败的事件被过滤")
    void getCachedEvents_invalidJson_shouldBeFiltered() {
        Long runId = 1001L;
        when(listOperations.range(anyString(), eq(0L), eq(-1L)))
                .thenReturn(List.of("invalid-json", "{valid}"));

        List<WebSocketEvent> result = publisher.getCachedEvents(runId);

        assertTrue(result.isEmpty()); // 两条都反序列化失败
    }

    @Test
    @DisplayName("getMissingEvents：过滤 eventSeq > lastEventSeq 的事件")
    void getMissingEvents_shouldFilterByLastEventSeq() throws Exception {
        Long runId = 1001L;
        WebSocketEvent e1 = buildEvent(runId, WebSocketEventType.NODE_STARTED);
        e1.setEventSeq(10L);
        WebSocketEvent e2 = buildEvent(runId, WebSocketEventType.OUTPUT_CHUNK);
        e2.setEventSeq(20L);
        WebSocketEvent e3 = buildEvent(runId, WebSocketEventType.NODE_FINISHED);
        e3.setEventSeq(30L);

        when(listOperations.range(anyString(), eq(0L), eq(-1L)))
                .thenReturn(List.of(
                        objectMapper.writeValueAsString(e1),
                        objectMapper.writeValueAsString(e2),
                        objectMapper.writeValueAsString(e3)));

        // lastEventSeq=15，应该返回 e2(seq=20) 和 e3(seq=30)
        List<WebSocketEvent> missing = publisher.getMissingEvents(runId, 15L);

        assertEquals(2, missing.size());
        assertEquals(20L, missing.get(0).getEventSeq());
        assertEquals(30L, missing.get(1).getEventSeq());
    }

    @Test
    @DisplayName("getMissingEvents：lastEventSeq 为 null 返回全部缓存事件")
    void getMissingEvents_nullLastEventSeq_shouldReturnAll() throws Exception {
        Long runId = 1001L;
        WebSocketEvent e1 = buildEvent(runId, WebSocketEventType.NODE_STARTED);
        e1.setEventSeq(1L);

        when(listOperations.range(anyString(), eq(0L), eq(-1L)))
                .thenReturn(List.of(objectMapper.writeValueAsString(e1)));

        List<WebSocketEvent> missing = publisher.getMissingEvents(runId, null);

        assertEquals(1, missing.size());
    }

    @Test
    @DisplayName("clearCache：删除 List 和清理序列号")
    void clearCache_shouldDeleteListAndClearSeq() {
        Long runId = 1001L;
        publisher.clearCache(runId);
        verify(redisTemplate, times(1)).delete("ws:events:" + runId);
        verify(seqGenerator, times(1)).clearSeq(runId);
    }

    @Test
    @DisplayName("publish：序列号递增验证")
    void publish_seqShouldIncrement() {
        Long runId = 1001L;
        when(seqGenerator.nextSeq(runId)).thenReturn(1L, 2L, 3L);

        publisher.publish(buildEvent(runId, WebSocketEventType.NODE_STARTED));
        publisher.publish(buildEvent(runId, WebSocketEventType.OUTPUT_CHUNK));
        publisher.publish(buildEvent(runId, WebSocketEventType.NODE_FINISHED));

        // 序列号生成器被调用 3 次
        verify(seqGenerator, times(3)).nextSeq(runId);
    }

    @Test
    @DisplayName("publish：trim 使用配置的缓存大小")
    void publish_shouldTrimToConfiguredSize() {
        // 重新创建 publisher，缓存大小设为 500
        WebSocketEventPublisher customPublisher = new WebSocketEventPublisher(
                redisTemplate, objectMapper, seqGenerator, 500);

        Long runId = 1001L;
        when(seqGenerator.nextSeq(runId)).thenReturn(1L);

        customPublisher.publish(buildEvent(runId, WebSocketEventType.OUTPUT_CHUNK));

        verify(listOperations, times(1)).trim(eq("ws:events:" + runId), eq(-500L), eq(-1L));
    }
}
