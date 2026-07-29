package com.agentforge.ws.handler;

import com.agentforge.ws.dto.WebSocketEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket 订阅管理与广播处理器。
 *
 * <p>核心职责：
 * <ul>
 *   <li>维护 runId → 订阅会话集合 的映射（{@link #subscriptions}）</li>
 *   <li>提供 subscribe/unsubscribe/unsubscribeAll 方法管理订阅</li>
 *   <li>提供 broadcast 方法向指定 runId 的所有订阅者推送事件</li>
 *   <li>处理失效会话的自动清理（发送失败时移除）</li>
 * </ul>
 *
 * <p>线程安全设计：
 * <ul>
 *   <li>外层 {@link ConcurrentHashMap} 保证 runId → Set 映射的线程安全</li>
 *   <li>内层 Set 用 {@link ConcurrentHashMap#newKeySet()} 保证会话集合的线程安全</li>
 *   <li>单个会话发送消息用 synchronized(session) 保证 WebSocketSession.sendMessage 的线程安全</li>
 * </ul>
 *
 * <p>失效会话清理：
 * <ul>
 *   <li>broadcast 时检查 {@link WebSocketSession#isOpen()}，关闭的会话直接移除</li>
 *   <li>发送失败（IOException）的会话也移除</li>
 *   <li>单个会话失败不影响其他会话的推送</li>
 * </ul>
 */
@Slf4j
@Component
public class WebSocketEventHandler {

    /**
     * runId → 订阅会话集合的映射。
     * <p>外层 ConcurrentHashMap 保证 put/get/computeIfAbsent 原子性；
     * 内层 Set 用 ConcurrentHashMap.newKeySet() 保证 add/remove 原子性。
     */
    private final ConcurrentHashMap<Long, Set<WebSocketSession>> subscriptions = new ConcurrentHashMap<>();

    /**
     * JSON 序列化器（用于把 WebSocketEvent 序列化为 TextMessage）。
     */
    private final ObjectMapper objectMapper;

    /**
     * 构造器注入 ObjectMapper。
     *
     * @param objectMapper Spring Boot 自动配置的 ObjectMapper
     */
    public WebSocketEventHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 订阅指定 runId 的事件。
     * <p>同一个会话可以订阅多个 runId（切换订阅场景）。
     *
     * @param runId   工作流执行记录 ID
     * @param session WebSocket 会话
     */
    public void subscribe(Long runId, WebSocketSession session) {
        if (runId == null || session == null) {
            log.warn("subscribe 参数为 null：runId={}, session={}", runId, session);
            return;
        }

        Set<WebSocketSession> sessions = subscriptions.computeIfAbsent(runId, k -> ConcurrentHashMap.newKeySet());
        sessions.add(session);
        log.debug("WebSocket 订阅：runId={}, sessionId={}, 当前订阅数={}",
                runId, session.getId(), sessions.size());
    }

    /**
     * 取消订阅指定 runId。
     *
     * @param runId   工作流执行记录 ID
     * @param session WebSocket 会话
     */
    public void unsubscribe(Long runId, WebSocketSession session) {
        if (runId == null || session == null) {
            return;
        }

        Set<WebSocketSession> sessions = subscriptions.get(runId);
        if (sessions != null) {
            boolean removed = sessions.remove(session);
            if (removed) {
                log.debug("WebSocket 取消订阅：runId={}, sessionId={}", runId, session.getId());
            }
            // 空集合清理（避免内存泄漏）
            if (sessions.isEmpty()) {
                subscriptions.remove(runId, sessions);
            }
        }
    }

    /**
     * 取消会话的所有订阅（会话关闭时调用）。
     * <p>遍历所有 runId，移除该 session。
     *
     * @param session 要移除的 WebSocket 会话
     */
    public void unsubscribeAll(WebSocketSession session) {
        if (session == null) {
            return;
        }

        // 遍历所有 runId，移除该 session
        subscriptions.forEach((runId, sessions) -> {
            if (sessions.remove(session)) {
                log.debug("WebSocket 会话关闭，移除订阅：runId={}, sessionId={}", runId, session.getId());
                // 空集合清理
                if (sessions.isEmpty()) {
                    subscriptions.remove(runId, sessions);
                }
            }
        });
    }

    /**
     * 向指定 runId 的所有订阅者广播事件。
     *
     * <p>推送策略：
     * <ul>
     *   <li>检查 session.isOpen()，关闭的会话直接移除</li>
     *   <li>用 synchronized(session) 保证单个会话的线程安全发送</li>
     *   <li>单个会话发送失败不影响其他会话</li>
     *   <li>失败的会话从订阅集合移除</li>
     * </ul>
     *
     * @param runId 工作流执行记录 ID
     * @param event 要推送的事件
     */
    public void broadcast(Long runId, WebSocketEvent event) {
        if (runId == null || event == null) {
            return;
        }

        Set<WebSocketSession> sessions = subscriptions.get(runId);
        if (sessions == null || sessions.isEmpty()) {
            // 无订阅者，正常情况（前端未连接）
            return;
        }

        // 序列化事件为 JSON
        String json;
        try {
            json = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            log.error("WebSocket 事件序列化失败：runId={}, event={}", runId, event, e);
            return;
        }

        TextMessage textMessage = new TextMessage(json);

        // 遍历会话发送，失败的移除
        sessions.removeIf(session -> !sendSafely(session, textMessage, runId));

        // 空集合清理
        if (sessions.isEmpty()) {
            subscriptions.remove(runId, sessions);
        }
    }

    /**
     * 安全发送消息到单个会话（处理 IOException 和会话关闭）。
     *
     * @param session     WebSocket 会话
     * @param textMessage 要发送的文本消息
     * @param runId       用于日志的 runId
     * @return true 发送成功；false 发送失败（会话应被移除）
     */
    private boolean sendSafely(WebSocketSession session, TextMessage textMessage, Long runId) {
        if (!session.isOpen()) {
            log.debug("WebSocket 会话已关闭，跳过发送：runId={}, sessionId={}", runId, session.getId());
            return false;
        }

        try {
            // WebSocketSession.sendMessage 不是线程安全的，需同步
            synchronized (session) {
                session.sendMessage(textMessage);
            }
            return true;
        } catch (IOException e) {
            log.warn("WebSocket 消息发送失败，移除会话：runId={}, sessionId={}, error={}",
                    runId, session.getId(), e.getMessage());
            return false;
        } catch (IllegalStateException e) {
            // 会话可能正在关闭中
            log.warn("WebSocket 会话状态异常，移除会话：runId={}, sessionId={}, error={}",
                    runId, session.getId(), e.getMessage());
            return false;
        }
    }

    /**
     * 获取指定 runId 的当前订阅者数量（用于监控）。
     *
     * @param runId 工作流执行记录 ID
     * @return 订阅者数量；runId 不存在返回 0
     */
    public int getSubscribersCount(Long runId) {
        Set<WebSocketSession> sessions = subscriptions.get(runId);
        return sessions == null ? 0 : sessions.size();
    }

    /**
     * 向单个会话发送事件（用于欢迎消息、心跳响应、补发事件等点对点场景）。
     *
     * @param session 目标会话
     * @param event   要发送的事件
     * @return true 发送成功；false 发送失败
     */
    public boolean sendToSession(WebSocketSession session, WebSocketEvent event) {
        if (session == null || event == null || !session.isOpen()) {
            return false;
        }

        String json;
        try {
            json = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            log.error("WebSocket 事件序列化失败：event={}", event, e);
            return false;
        }

        return sendSafely(session, new TextMessage(json), null);
    }

    /**
     * 清理所有订阅（用于测试或优雅关闭）。
     */
    public void clearAll() {
        subscriptions.clear();
    }
}
