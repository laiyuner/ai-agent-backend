package com.agentforge.ws.handler;

import com.agentforge.ws.dto.WebSocketEvent;
import com.agentforge.ws.dto.WebSocketEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * WebSocketEventHandler 单元测试。
 *
 * <p>测试覆盖：
 * <ul>
 *   <li>subscribe/unsubscribe 基本订阅管理</li>
 *   <li>unsubscribeAll 会话关闭清理</li>
 *   <li>broadcast 向多个订阅者推送</li>
 *   <li>多线程广播线程安全</li>
 *   <li>失效会话自动清理</li>
 *   <li>sendToSession 点对点发送</li>
 *   <li>null 参数边界情况</li>
 * </ul>
 *
 * <p>所有依赖用 Mockito mock，不依赖 Redis 和真实 WebSocket 连接。
 */
@DisplayName("WebSocketEventHandler 单元测试")
class WebSocketEventHandlerTest {

    private WebSocketEventHandler handler;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules(); // 注册 JavaTimeModule 支持 OffsetDateTime
        handler = new WebSocketEventHandler(objectMapper);
    }

    private WebSocketSession mockSession(String id) throws IOException {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    private WebSocketEvent buildEvent(Long runId, String nodeKey) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("chunk", "test-chunk");
        return WebSocketEvent.of(WebSocketEventType.OUTPUT_CHUNK, runId, nodeKey, payload);
    }

    @Test
    @DisplayName("subscribe：订阅后订阅数增加")
    void subscribe_shouldIncreaseSubscriberCount() throws IOException {
        WebSocketSession session = mockSession("s1");
        Long runId = 1001L;

        handler.subscribe(runId, session);

        assertEquals(1, handler.getSubscribersCount(runId));
    }

    @Test
    @DisplayName("subscribe：同一会话订阅同一 runId 不重复计数")
    void subscribe_sameSessionSameRunId_shouldNotDuplicate() throws IOException {
        WebSocketSession session = mockSession("s1");
        Long runId = 1001L;

        handler.subscribe(runId, session);
        handler.subscribe(runId, session); // 重复订阅

        assertEquals(1, handler.getSubscribersCount(runId));
    }

    @Test
    @DisplayName("subscribe：不同会话订阅同一 runId 计数正确")
    void subscribe_multipleSessions_shouldAggregate() throws IOException {
        WebSocketSession s1 = mockSession("s1");
        WebSocketSession s2 = mockSession("s2");
        Long runId = 1001L;

        handler.subscribe(runId, s1);
        handler.subscribe(runId, s2);

        assertEquals(2, handler.getSubscribersCount(runId));
    }

    @Test
    @DisplayName("subscribe：null 参数安全处理")
    void subscribe_nullArgs_shouldNotThrow() {
        assertDoesNotThrow(() -> handler.subscribe(null, mock(WebSocketSession.class)));
        assertDoesNotThrow(() -> handler.subscribe(1001L, null));
        assertEquals(0, handler.getSubscribersCount(1001L));
    }

    @Test
    @DisplayName("unsubscribe：退订后订阅数减少")
    void unsubscribe_shouldDecreaseSubscriberCount() throws IOException {
        WebSocketSession session = mockSession("s1");
        Long runId = 1001L;
        handler.subscribe(runId, session);

        handler.unsubscribe(runId, session);

        assertEquals(0, handler.getSubscribersCount(runId));
    }

    @Test
    @DisplayName("unsubscribe：退订不存在的 runId 不报错")
    void unsubscribe_nonExistentRunId_shouldNotThrow() throws IOException {
        WebSocketSession session = mockSession("s1");
        assertDoesNotThrow(() -> handler.unsubscribe(9999L, session));
    }

    @Test
    @DisplayName("unsubscribeAll：会话关闭时移除所有 runId 的订阅")
    void unsubscribeAll_shouldRemoveFromAllRunIds() throws IOException {
        WebSocketSession session = mockSession("s1");
        handler.subscribe(1001L, session);
        handler.subscribe(1002L, session);

        handler.unsubscribeAll(session);

        assertEquals(0, handler.getSubscribersCount(1001L));
        assertEquals(0, handler.getSubscribersCount(1002L));
    }

    @Test
    @DisplayName("broadcast：所有订阅者收到消息")
    void broadcast_allSubscribersShouldReceive() throws IOException {
        WebSocketSession s1 = mockSession("s1");
        WebSocketSession s2 = mockSession("s2");
        Long runId = 1001L;
        handler.subscribe(runId, s1);
        handler.subscribe(runId, s2);

        handler.broadcast(runId, buildEvent(runId, "node1"));

        verify(s1, times(1)).sendMessage(any(TextMessage.class));
        verify(s2, times(1)).sendMessage(any(TextMessage.class));
    }

    @Test
    @DisplayName("broadcast：无订阅者时不报错")
    void broadcast_noSubscribers_shouldNotThrow() {
        assertDoesNotThrow(() -> handler.broadcast(9999L, buildEvent(9999L, "node1")));
    }

    @Test
    @DisplayName("broadcast：失效会话（已关闭）被自动清理")
    void broadcast_closedSessionShouldBeRemoved() throws IOException {
        WebSocketSession openSession = mockSession("open");
        WebSocketSession closedSession = mockSession("closed");
        when(closedSession.isOpen()).thenReturn(false); // 模拟已关闭

        Long runId = 1001L;
        handler.subscribe(runId, openSession);
        handler.subscribe(runId, closedSession);

        handler.broadcast(runId, buildEvent(runId, "node1"));

        // openSession 收到消息
        verify(openSession, times(1)).sendMessage(any(TextMessage.class));
        // closedSession 未收到消息
        verify(closedSession, never()).sendMessage(any(TextMessage.class));
        // closedSession 被清理，只剩 openSession
        assertEquals(1, handler.getSubscribersCount(runId));
    }

    @Test
    @DisplayName("broadcast：发送失败（IOException）的会话被清理")
    void broadcast_ioExceptionSessionShouldBeRemoved() throws IOException {
        WebSocketSession goodSession = mockSession("good");
        WebSocketSession badSession = mockSession("bad");
        // badSession 发送时抛 IOException
        doThrow(new IOException("connection reset"))
                .when(badSession).sendMessage(any(TextMessage.class));

        Long runId = 1001L;
        handler.subscribe(runId, goodSession);
        handler.subscribe(runId, badSession);

        handler.broadcast(runId, buildEvent(runId, "node1"));

        // goodSession 收到消息
        verify(goodSession, times(1)).sendMessage(any(TextMessage.class));
        // badSession 被清理
        assertEquals(1, handler.getSubscribersCount(runId));
    }

    @Test
    @DisplayName("broadcast：单个会话失败不影响其他会话")
    void broadcast_oneFailureShouldNotAffectOthers() throws IOException {
        WebSocketSession s1 = mockSession("s1");
        WebSocketSession s2 = mockSession("s2");
        WebSocketSession s3 = mockSession("s3");
        doThrow(new IOException("fail"))
                .when(s2).sendMessage(any(TextMessage.class));

        Long runId = 1001L;
        handler.subscribe(runId, s1);
        handler.subscribe(runId, s2);
        handler.subscribe(runId, s3);

        handler.broadcast(runId, buildEvent(runId, "node1"));

        verify(s1, times(1)).sendMessage(any(TextMessage.class));
        verify(s2, times(1)).sendMessage(any(TextMessage.class)); // 尝试了但失败
        verify(s3, times(1)).sendMessage(any(TextMessage.class));
        // s2 被清理，s1 和 s3 保留
        assertEquals(2, handler.getSubscribersCount(runId));
    }

    @Test
    @DisplayName("broadcast：null 参数安全处理")
    void broadcast_nullArgs_shouldNotThrow() {
        assertDoesNotThrow(() -> handler.broadcast(null, buildEvent(1L, "n")));
        assertDoesNotThrow(() -> handler.broadcast(1L, null));
    }

    @Test
    @DisplayName("多线程广播：10 个并发会话都能收到消息")
    void broadcast_concurrent_shouldAllReceive() throws Exception {
        int sessionCount = 10;
        WebSocketSession[] sessions = new WebSocketSession[sessionCount];
        Long runId = 1001L;

        for (int i = 0; i < sessionCount; i++) {
            sessions[i] = mockSession("s" + i);
            handler.subscribe(runId, sessions[i]);
        }

        int threadCount = 5;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);

        for (int t = 0; t < threadCount; t++) {
            executor.submit(() -> {
                try {
                    handler.broadcast(runId, buildEvent(runId, "node1"));
                    successCount.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS), "多线程广播应在 5 秒内完成");
        assertEquals(threadCount, successCount.get(), "所有线程应成功广播");

        // 每个会话应该收到 threadCount 次消息
        for (WebSocketSession session : sessions) {
            verify(session, times(threadCount)).sendMessage(any(TextMessage.class));
        }

        executor.shutdown();
    }

    @Test
    @DisplayName("sendToSession：成功发送返回 true")
    void sendToSession_openSession_shouldReturnTrue() throws IOException {
        WebSocketSession session = mockSession("s1");
        WebSocketEvent event = buildEvent(1001L, "node1");

        boolean result = handler.sendToSession(session, event);

        assertTrue(result);
        verify(session, times(1)).sendMessage(any(TextMessage.class));
    }

    @Test
    @DisplayName("sendToSession：关闭的会话返回 false")
    void sendToSession_closedSession_shouldReturnFalse() throws IOException {
        WebSocketSession session = mockSession("s1");
        when(session.isOpen()).thenReturn(false);

        boolean result = handler.sendToSession(session, buildEvent(1L, "n"));

        assertFalse(result);
        verify(session, never()).sendMessage(any(TextMessage.class));
    }

    @Test
    @DisplayName("sendToSession：null 参数返回 false")
    void sendToSession_nullArgs_shouldReturnFalse() {
        assertFalse(handler.sendToSession(null, buildEvent(1L, "n")));
        assertFalse(handler.sendToSession(mock(WebSocketSession.class), null));
    }

    @Test
    @DisplayName("sendToSession：IOException 返回 false")
    void sendToSession_ioException_shouldReturnFalse() throws IOException {
        WebSocketSession session = mockSession("s1");
        doThrow(new IOException("broken pipe"))
                .when(session).sendMessage(any(TextMessage.class));

        boolean result = handler.sendToSession(session, buildEvent(1L, "n"));

        assertFalse(result);
    }

    @Test
    @DisplayName("getSubscribersCount：不存在的 runId 返回 0")
    void getSubscribersCount_nonExistentRunId_shouldReturnZero() {
        assertEquals(0, handler.getSubscribersCount(9999L));
    }

    @Test
    @DisplayName("clearAll：清理所有订阅")
    void clearAll_shouldRemoveAllSubscriptions() throws IOException {
        handler.subscribe(1001L, mockSession("s1"));
        handler.subscribe(1002L, mockSession("s2"));

        handler.clearAll();

        assertEquals(0, handler.getSubscribersCount(1001L));
        assertEquals(0, handler.getSubscribersCount(1002L));
    }
}
