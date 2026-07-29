package com.agentforge.ws.handler;

import com.agentforge.run.entity.WorkflowRun;
import com.agentforge.run.mapper.WorkflowRunMapper;
import com.agentforge.ws.dto.WebSocketClientMessage;
import com.agentforge.ws.dto.WebSocketEvent;
import com.agentforge.ws.dto.WebSocketEventType;
import com.agentforge.ws.redis.WebSocketEventPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工作流 WebSocket 端点处理器。
 *
 * <p>URL 模式：{@code /ws/v1/runs/{runId}?token={jwt}}
 *
 * <p>核心职责：
 * <ul>
 *   <li>连接建立时从 URI 提取 runId，从 attributes 提取 userId（由 JwtHandshakeInterceptor 写入）</li>
 *   <li>权限校验：只有触发该 run 的用户（triggeredBy == userId）才能订阅</li>
 *   <li>订阅事件：调用 {@link WebSocketEventHandler#subscribe}</li>
 *   <li>处理客户端消息：subscribe/unsubscribe/heartbeat/replay</li>
 *   <li>连接关闭时移除所有订阅</li>
 * </ul>
 *
 * <p>会话级状态：
 * <ul>
 *   <li>{@code sessionRunIds}：每个会话当前订阅的 runId 集合（支持切换订阅）</li>
 *   <li>同一会话可订阅多个 runId（前端切换查看不同工作流执行）</li>
 * </ul>
 */
@Slf4j
public class WorkflowWebSocketHandler extends TextWebSocketHandler {

    /**
     * 会话级属性 key：当前会话订阅的 runId 集合。
     * <p>用 ConcurrentHashMap.newKeySet() 保证线程安全。
     */
    private static final String ATTR_SUBSCRIBED_RUN_IDS = "subscribedRunIds";

    /**
     * 会话级属性 key：当前用户 ID（由 JwtHandshakeInterceptor 写入）。
     */
    private static final String ATTR_USER_ID = "userId";

    /**
     * 会话级属性 key：当前用户名（由 JwtHandshakeInterceptor 写入）。
     */
    private static final String ATTR_USERNAME = "username";

    /**
     * 订阅事件处理器。
     */
    private final WebSocketEventHandler eventHandler;

    /**
     * 事件发布器（用于 replay 时读取缓存事件）。
     */
    private final WebSocketEventPublisher eventPublisher;

    /**
     * JSON 序列化器。
     */
    private final ObjectMapper objectMapper;

    /**
     * 工作流执行记录 Mapper（用于权限校验）。
     */
    private final WorkflowRunMapper workflowRunMapper;

    /**
     * 构造器注入。
     *
     * @param eventHandler       订阅事件处理器
     * @param eventPublisher     事件发布器
     * @param objectMapper       JSON 序列化器
     * @param workflowRunMapper  工作流执行记录 Mapper
     */
    public WorkflowWebSocketHandler(WebSocketEventHandler eventHandler,
                                     WebSocketEventPublisher eventPublisher,
                                     ObjectMapper objectMapper,
                                     WorkflowRunMapper workflowRunMapper) {
        this.eventHandler = eventHandler;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.workflowRunMapper = workflowRunMapper;
    }

    /**
     * 连接建立后处理。
     *
     * <p>处理流程：
     * <ol>
     *   <li>从 URI 提取 runId</li>
     *   <li>从 attributes 提取 userId</li>
     *   <li>初始化会话级 subscribedRunIds 集合</li>
     *   <li>权限校验：triggeredBy == userId</li>
     *   <li>订阅事件</li>
     *   <li>发送欢迎消息</li>
     * </ol>
     *
     * @param session WebSocket 会话
     */
    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Long userId = getUserIdFromSession(session);
        if (userId == null) {
            log.warn("WebSocket 连接建立但 userId 为 null，关闭会话：sessionId={}", session.getId());
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }

        // 初始化会话级订阅集合
        session.getAttributes().put(ATTR_SUBSCRIBED_RUN_IDS, ConcurrentHashMap.newKeySet());

        // 从 URI 提取 runId
        Long runId = extractRunIdFromUri(session.getUri());
        if (runId == null) {
            log.warn("WebSocket 连接 URI 无效，缺少 runId：sessionId={}", session.getId());
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }

        // 权限校验
        if (!checkRunPermission(runId, userId)) {
            log.warn("WebSocket 权限校验失败：runId={}, userId={}", runId, userId);
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }

        // 订阅
        subscribeRunId(session, runId);

        // 发送欢迎消息
        sendWelcomeMessage(session, runId);

        log.info("WebSocket 连接建立：sessionId={}, userId={}, runId={}",
                session.getId(), userId, runId);
    }

    /**
     * 处理客户端发送的文本消息。
     *
     * <p>支持的消息类型：
     * <ul>
     *   <li>{@code subscribe}：订阅新的 runId（切换订阅）</li>
     *   <li>{@code unsubscribe}：取消当前订阅</li>
     *   <li>{@code heartbeat}：心跳，响应 heartbeat_ack</li>
     *   <li>{@code replay}：补发缺失事件</li>
     * </ul>
     *
     * @param session WebSocket 会话
     * @param message 文本消息
     */
    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        WebSocketClientMessage clientMessage;
        try {
            clientMessage = objectMapper.readValue(message.getPayload(), WebSocketClientMessage.class);
        } catch (Exception e) {
            log.warn("WebSocket 消息解析失败：sessionId={}, payload={}", session.getId(), message.getPayload(), e);
            return;
        }

        if (clientMessage.getType() == null) {
            return;
        }

        Long userId = getUserIdFromSession(session);
        if (userId == null) {
            return;
        }

        switch (clientMessage.getType()) {
            case "subscribe" -> handleSubscribe(session, clientMessage, userId);
            case "unsubscribe" -> handleUnsubscribe(session, clientMessage);
            case "heartbeat" -> handleHeartbeat(session);
            case "replay" -> handleReplay(session, clientMessage, userId);
            default -> log.debug("未知 WebSocket 消息类型：{}", clientMessage.getType());
        }
    }

    /**
     * 连接关闭后处理：移除所有订阅。
     *
     * @param session WebSocket 会话
     * @param status  关闭状态
     */
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        eventHandler.unsubscribeAll(session);
        log.info("WebSocket 连接关闭：sessionId={}, status={}", session.getId(), status);
    }

    /**
     * 处理订阅消息。
     * <p>切换订阅：先取消旧的所有订阅，再订阅新的 runId。
     */
    private void handleSubscribe(WebSocketSession session, WebSocketClientMessage message, Long userId) {
        Long runId = message.getRunId();
        if (runId == null) {
            return;
        }

        if (!checkRunPermission(runId, userId)) {
            log.warn("WebSocket subscribe 权限校验失败：runId={}, userId={}", runId, userId);
            sendErrorEvent(session, "订阅权限不足：runId=" + runId);
            return;
        }

        subscribeRunId(session, runId);
        sendWelcomeMessage(session, runId);
    }

    /**
     * 处理取消订阅消息。
     */
    private void handleUnsubscribe(WebSocketSession session, WebSocketClientMessage message) {
        Long runId = message.getRunId();
        if (runId == null) {
            return;
        }
        unsubscribeRunId(session, runId);
    }

    /**
     * 处理心跳消息：响应 heartbeat_ack。
     */
    private void handleHeartbeat(WebSocketSession session) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("timestamp", OffsetDateTime.now().toString());
        WebSocketEvent ackEvent = WebSocketEvent.of(WebSocketEventType.HEARTBEAT_ACK, null, null, payload);
        eventHandler.sendToSession(session, ackEvent);
    }

    /**
     * 处理补发消息：根据 lastEventSeq 从 Redis List 补发缺失事件。
     */
    private void handleReplay(WebSocketSession session, WebSocketClientMessage message, Long userId) {
        Long runId = message.getRunId();
        Long lastEventSeq = message.getLastEventSeq();

        if (runId == null) {
            return;
        }

        // 权限校验
        if (!checkRunPermission(runId, userId)) {
            log.warn("WebSocket replay 权限校验失败：runId={}, userId={}", runId, userId);
            return;
        }

        // 获取缺失事件
        List<WebSocketEvent> missingEvents = eventPublisher.getMissingEvents(runId, lastEventSeq);

        // 逐个补发
        for (WebSocketEvent event : missingEvents) {
            eventHandler.sendToSession(session, event);
        }

        // 发送补发结果
        Map<String, Object> replayResultPayload = new HashMap<>();
        replayResultPayload.put("lastEventSeq", lastEventSeq);
        replayResultPayload.put("replayedCount", missingEvents.size());
        WebSocketEvent replayResult = WebSocketEvent.of(
                WebSocketEventType.REPLAY_RESULT, runId, null, replayResultPayload);
        eventHandler.sendToSession(session, replayResult);

        log.info("WebSocket 补发完成：sessionId={}, runId={}, lastEventSeq={}, replayed={}",
                session.getId(), runId, lastEventSeq, missingEvents.size());
    }

    /**
     * 订阅指定 runId（更新会话级状态 + 调用 eventHandler.subscribe）。
     */
    @SuppressWarnings("unchecked")
    private void subscribeRunId(WebSocketSession session, Long runId) {
        java.util.Set<Long> subscribedRunIds = (java.util.Set<Long>) session.getAttributes()
                .get(ATTR_SUBSCRIBED_RUN_IDS);
        if (subscribedRunIds != null) {
            subscribedRunIds.add(runId);
        }
        eventHandler.subscribe(runId, session);
    }

    /**
     * 取消订阅指定 runId。
     */
    @SuppressWarnings("unchecked")
    private void unsubscribeRunId(WebSocketSession session, Long runId) {
        java.util.Set<Long> subscribedRunIds = (java.util.Set<Long>) session.getAttributes()
                .get(ATTR_SUBSCRIBED_RUN_IDS);
        if (subscribedRunIds != null) {
            subscribedRunIds.remove(runId);
        }
        eventHandler.unsubscribe(runId, session);
    }

    /**
     * 从会话 attributes 获取 userId。
     */
    private Long getUserIdFromSession(WebSocketSession session) {
        Object userId = session.getAttributes().get(ATTR_USER_ID);
        if (userId instanceof Long) {
            return (Long) userId;
        }
        if (userId instanceof Number) {
            return ((Number) userId).longValue();
        }
        return null;
    }

    /**
     * 从 URI 提取 runId。
     * <p>URI 模式：/ws/v1/runs/{runId}
     */
    private Long extractRunIdFromUri(URI uri) {
        if (uri == null) {
            return null;
        }
        String path = uri.getPath();
        if (path == null) {
            return null;
        }

        // 路径格式：/ws/v1/runs/1001
        String[] parts = path.split("/");
        // parts = ["", "ws", "v1", "runs", "1001"]
        if (parts.length < 5) {
            return null;
        }

        try {
            return Long.parseLong(parts[4]);
        } catch (NumberFormatException e) {
            log.warn("URI 中 runId 格式无效：path={}", path);
            return null;
        }
    }

    /**
     * 权限校验：用户是否可访问该 runId。
     * <p>规则：run.triggeredBy == userId（只有触发者能订阅）。
     * <p>后续可扩展：管理员可订阅任意 run。
     *
     * @param runId  工作流执行记录 ID
     * @param userId 当前用户 ID
     * @return true 可访问；false 不可访问
     */
    private boolean checkRunPermission(Long runId, Long userId) {
        if (runId == null || userId == null) {
            return false;
        }

        WorkflowRun run = workflowRunMapper.findById(runId);
        if (run == null) {
            log.warn("权限校验失败：runId={} 不存在", runId);
            return false;
        }

        return userId.equals(run.getTriggeredBy());
    }

    /**
     * 发送欢迎消息（连接建立或切换订阅后）。
     */
    private void sendWelcomeMessage(WebSocketSession session, Long runId) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("runId", runId);
        payload.put("serverTime", OffsetDateTime.now().toString());
        payload.put("message", "connected");
        WebSocketEvent welcomeEvent = WebSocketEvent.of(
                WebSocketEventType.RUN_STARTED, runId, null, payload);
        // 用 sendToSession 而非 publish（欢迎消息不缓存、不广播）
        eventHandler.sendToSession(session, welcomeEvent);
    }

    /**
     * 发送错误事件给单个会话。
     */
    private void sendErrorEvent(WebSocketSession session, String errorMsg) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("error", errorMsg);
        payload.put("timestamp", OffsetDateTime.now().toString());
        // 用 LOG 事件承载错误（避免新增事件类型）
        WebSocketEvent errorEvent = WebSocketEvent.of(
                WebSocketEventType.LOG, null, null, payload);
        eventHandler.sendToSession(session, errorEvent);
    }
}
