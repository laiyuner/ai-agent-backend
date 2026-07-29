package com.agentforge;

import com.agentforge.common.ApiResponse;
import com.agentforge.run.engine.MockNodeRunner;
import com.agentforge.user.dto.LoginRequest;
import com.agentforge.user.dto.LoginResponse;
import com.agentforge.ws.dto.WebSocketEvent;
import com.agentforge.ws.dto.WebSocketEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 3d 端到端测试：WebSocket 实时推送。
 *
 * <p>验证 WebSocket 实时推送的核心场景：
 * <ul>
 *   <li>正常订阅：触发执行 → WebSocket 连接 → 接收节点/工作流事件</li>
 *   <li>权限校验：admin 触发的 run，developer 无法订阅（连接被关闭）</li>
 *   <li>断线重连：连接 → 断开 → 重连 → replay → 接收缺失事件</li>
 *   <li>多订阅者：两个客户端订阅同一 runId，都能收到事件</li>
 *   <li>心跳：发送 heartbeat → 收到 HEARTBEAT_ACK</li>
 *   <li>无效 token：握手被拒绝（连接失败）</li>
 * </ul>
 *
 * <p>运行方式：
 * <pre>
 * cd backend
 * mvn test -Dtest=Phase3dEndToEndTest -DRUN_E2E_TESTS=true
 * </pre>
 *
 * <p>前提条件：
 * <ul>
 *   <li>VM 192.168.98.146 上的 PostgreSQL/Redis 已启动且本机可访问</li>
 *   <li>数据库 ai_agent 已创建（Flyway 会自动迁移）</li>
 *   <li>agentforge.node-runner.type=mock（使用 MockNodeRunner，无需 Python Agent）</li>
 *   <li>本测试会清空并重建数据库，请勿在生产库上运行</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
@TestPropertySource(properties = {
        "agentforge.rate-limit.enabled=false",
        "agentforge.node-runner.type=mock"
})
@EnabledIfEnvironmentVariable(
        named = "RUN_E2E_TESTS", matches = "true",
        disabledReason = "需要真实 VM 上的 PostgreSQL/Redis，且显式设置 RUN_E2E_TESTS=true 才运行"
)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase3dEndToEndTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Flyway flyway;

    @Autowired
    private MockNodeRunner mockNodeRunner;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private TestRestTemplate restTemplate;
    private String adminToken;
    private String developerToken;
    private Long developerUserId;

    @BeforeAll
    void cleanDatabase() {
        flyway.clean();
        flyway.migrate();
    }

    @BeforeEach
    void setUp() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(30));

        RestTemplateBuilder builder = new RestTemplateBuilder().requestFactory(() -> requestFactory);
        restTemplate = new TestRestTemplate(builder);

        adminToken = loginAndGetToken("admin", "admin123");

        // 每个测试前清理 MockNodeRunner 的行为配置
        mockNodeRunner.clearBehaviors();

        // 清理 Redis 中所有 WebSocket 事件缓存和序列号（避免前次测试残留干扰）
        // 注意：flyway.clean() 会重置数据库自增序列，runId 会从 1 开始，
        // 如果不清理 Redis，前次测试的 ws:events:1 等 key 会残留，干扰 replay 测试
        cleanAllWsRedisKeys();

        // 创建 developer 用户（用于权限校验测试），仅首次创建；后续已存在则跳过
        if (developerToken == null) {
            setupDeveloperUser();
        }
    }

    /**
     * 清理 Redis 中所有 WebSocket 相关的键（ws:events:* 和 ws:seq:*）。
     * <p>每个测试方法前调用，确保 Redis 缓存从空状态开始。
     */
    private void cleanAllWsRedisKeys() {
        try {
            // 删除所有 ws:events:* 键（事件缓存）
            java.util.Set<String> eventKeys = stringRedisTemplate.keys("ws:events:*");
            if (eventKeys != null && !eventKeys.isEmpty()) {
                stringRedisTemplate.delete(eventKeys);
            }
            // 删除所有 ws:seq:* 键（序列号）
            java.util.Set<String> seqKeys = stringRedisTemplate.keys("ws:seq:*");
            if (seqKeys != null && !seqKeys.isEmpty()) {
                stringRedisTemplate.delete(seqKeys);
            }
        } catch (Exception e) {
            // 清理失败不影响测试（最坏情况是 replay 多收几个旧事件）
        }
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    /**
     * 构造 ws:// 端点 URL。
     */
    private String wsUrl(Long runId, String token) {
        return "ws://localhost:" + port + "/ws/v1/runs/" + runId + "?token=" + token;
    }

    /**
     * 登录并返回 access token。
     */
    private String loginAndGetToken(String username, String password) {
        LoginRequest req = new LoginRequest(username, password);
        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl() + "/api/v1/auth/login", req, String.class);
        assertEquals(200, response.getStatusCode().value());
        try {
            ApiResponse<LoginResponse> apiResponse = objectMapper.readValue(
                    response.getBody(),
                    objectMapper.getTypeFactory().constructParametricType(
                            ApiResponse.class, LoginResponse.class));
            return apiResponse.getData().getAccessToken();
        } catch (Exception e) {
            fail("登录响应解析失败: " + e.getMessage());
            return null;
        }
    }

    /**
     * 构造带 Bearer token 的请求头。
     */
    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return headers;
    }

    /**
     * 创建 developer 用户并登录（用于权限校验测试）。
     * <p>流程：admin 创建用户 → 分配 DEVELOPER 角色（id=2） → 登录获取 token。
     */
    private void setupDeveloperUser() {
        // 1. admin 创建 developer 用户
        Map<String, Object> createUserReq = Map.of(
                "username", "dev-ws-e2e",
                "password", "devPass123",
                "email", "dev-ws-e2e@agentforge.test",
                "displayName", "WS E2E Developer"
        );

        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users",
                HttpMethod.POST,
                new HttpEntity<>(createUserReq, authHeaders(adminToken)),
                String.class);

        // 用户可能已存在（前一个测试方法创建过），状态码非 200 也继续
        if (createResp.getStatusCode().is2xxSuccessful()) {
            developerUserId = extractId(createResp.getBody());
        } else {
            // 用户已存在，查询获取 userId
            developerUserId = queryUserIdByUsername("dev-ws-e2e");
        }

        // 2. admin 为 developer 分配 DEVELOPER 角色（V1.0.1 中 DEVELOPER 角色 id=2）
        if (developerUserId != null) {
            Map<String, Object> assignRoleReq = Map.of("roleId", 2);
            restTemplate.exchange(
                    baseUrl() + "/api/v1/users/" + developerUserId + "/roles",
                    HttpMethod.POST,
                    new HttpEntity<>(assignRoleReq, authHeaders(adminToken)),
                    String.class);
        }

        // 3. developer 登录
        developerToken = loginAndGetToken("dev-ws-e2e", "devPass123");
        assertNotNull(developerToken, "developer 登录应成功");
    }

    /**
     * 通过用户名查询 userId（用户已存在场景）。
     */
    private Long queryUserIdByUsername(String username) {
        try {
            ResponseEntity<String> resp = restTemplate.exchange(
                    baseUrl() + "/api/v1/users?keyword=" + username,
                    HttpMethod.GET,
                    new HttpEntity<>(authHeaders(adminToken)),
                    String.class);
            if (resp.getStatusCode().is2xxSuccessful() && resp.getBody() != null) {
                Map<String, Object> map = objectMapper.readValue(resp.getBody(), Map.class);
                Object data = map.get("data");
                if (data instanceof List<?> list && !list.isEmpty()) {
                    Object first = list.get(0);
                    if (first instanceof Map<?, ?> firstMap) {
                        Object id = firstMap.get("id");
                        if (id instanceof Number) {
                            return ((Number) id).longValue();
                        }
                    }
                }
            }
        } catch (Exception e) {
            // 查询失败返回 null
        }
        return null;
    }

    /**
     * 从 JSON 响应中提取 id 字段。
     */
    private Long extractId(String json) {
        try {
            Map<String, Object> map = objectMapper.readValue(json, Map.class);
            Object data = map.get("data");
            if (data instanceof Map) {
                Object id = ((Map<String, Object>) data).get("id");
                if (id instanceof Number) {
                    return ((Number) id).longValue();
                }
            }
            fail("无法从响应中提取 id: " + json);
            return null;
        } catch (Exception e) {
            fail("JSON 解析失败: " + e.getMessage());
            return null;
        }
    }

    /**
     * 创建 Agent 并返回 ID。
     */
    private Long createAgent(String name) {
        Map<String, Object> createReq = Map.of(
                "name", name,
                "description", "Test agent for WS e2e",
                "systemPrompt", "You are a test assistant",
                "llmProvider", "zhipu",
                "llmModel", "glm-4-flash"
        );

        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value(), "创建 Agent 应返回 200: " + resp.getBody());
        return extractId(resp.getBody());
    }

    /**
     * 创建工作流（DRAFT 状态）并返回 ID。
     */
    private Long createWorkflow(String name, List<Map<String, Object>> nodes,
                                List<Map<String, Object>> edges) {
        Map<String, Object> createReq = Map.of(
                "name", name,
                "nodes", nodes,
                "edges", edges
        );

        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value(), "创建工作流应返回 200: " + resp.getBody());
        return extractId(resp.getBody());
    }

    /**
     * 创建工作流并发布，返回工作流 ID。
     */
    private Long createAndPublishWorkflow(String name, List<Map<String, Object>> nodes,
                                          List<Map<String, Object>> edges) {
        Long workflowId = createWorkflow(name, nodes, edges);

        ResponseEntity<String> publishResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId + "/publish",
                HttpMethod.POST,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, publishResp.getStatusCode().value(), "发布工作流应返回 200: " + publishResp.getBody());
        return workflowId;
    }

    /**
     * 触发工作流执行并返回 runId。
     */
    private Long triggerRun(Long workflowId, String input) {
        Map<String, Object> runReq = Map.of("input", input);

        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId + "/runs",
                HttpMethod.POST,
                new HttpEntity<>(runReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value(), "触发执行应返回 200: " + resp.getBody());
        Long runId = extractId(resp.getBody());
        assertNotNull(runId, "runId 不应为空");
        return runId;
    }

    /**
     * 轮询等待执行记录达到指定状态。
     */
    private String waitForRunStatus(Long runId, String expectedStatus, long timeoutMs) {
        long start = System.currentTimeMillis();
        String lastBody = "";

        while (System.currentTimeMillis() - start < timeoutMs) {
            ResponseEntity<String> resp = restTemplate.exchange(
                    baseUrl() + "/api/v1/runs/" + runId,
                    HttpMethod.GET,
                    new HttpEntity<>(authHeaders(adminToken)),
                    String.class);

            assertEquals(200, resp.getStatusCode().value(), "查询执行详情应返回 200");
            lastBody = resp.getBody();
            if (lastBody != null && lastBody.contains("\"status\":\"" + expectedStatus + "\"")) {
                return lastBody;
            }

            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("轮询被中断");
            }
        }

        fail("超时等待 run " + runId + " 达到状态 " + expectedStatus
                + "（" + timeoutMs + "ms），最后响应: " + lastBody);
        return null;
    }

    // ============ WebSocket 客户端辅助 ============

    /**
     * 创建一个 WebSocket 客户端并连接到指定 runId。
     *
     * @param runId       工作流执行记录 ID
     * @param token       JWT token
     * @param receivedEvents 接收事件的队列（线程安全）
     * @param closeLatch  连接关闭的 CountDownLatch（可 null）
     * @param connectTimeoutMs 连接超时（毫秒）
     * @return WebSocketSession（连接成功后返回）
     */
    private WebSocketSession connectWebSocket(Long runId, String token,
                                               ConcurrentLinkedQueue<WebSocketEvent> receivedEvents,
                                               CountDownLatch closeLatch,
                                               long connectTimeoutMs) throws Exception {
        StandardWebSocketClient client = new StandardWebSocketClient();

        WebSocketHandler handler = new WebSocketHandler() {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) {
                // 连接建立
            }

            @Override
            public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
                try {
                    String payload = message.getPayload().toString();
                    WebSocketEvent event = objectMapper.readValue(payload, WebSocketEvent.class);
                    receivedEvents.add(event);
                } catch (Exception e) {
                    // 解析失败忽略
                }
            }

            @Override
            public void handleTransportError(WebSocketSession session, Throwable exception) {
                if (closeLatch != null) {
                    closeLatch.countDown();
                }
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) {
                if (closeLatch != null) {
                    closeLatch.countDown();
                }
            }

            @Override
            public boolean supportsPartialMessages() {
                return false;
            }
        };

        // 注意：doHandshake 用 String URL 重载最简单，避免 null 参数的重载匹配歧义
        // JWT token 是 base64url 编码（A-Za-z0-9-_.），不含 URI 模板变量字符 {}，安全拼接
        return client.doHandshake(handler, wsUrl(runId, token))
                .get(connectTimeoutMs, TimeUnit.MILLISECONDS);
    }

    /**
     * 通过 WebSocket 会话发送客户端消息。
     */
    private void sendClientMessage(WebSocketSession session, Map<String, Object> message) throws Exception {
        String json = objectMapper.writeValueAsString(message);
        session.sendMessage(new TextMessage(json));
    }

    /**
     * 等待接收到指定类型的事件，返回第一个匹配的事件。
     */
    private WebSocketEvent waitForEvent(ConcurrentLinkedQueue<WebSocketEvent> events,
                                         WebSocketEventType eventType,
                                         long timeoutMs) throws InterruptedException {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutMs) {
            for (WebSocketEvent event : events) {
                if (event.getEventType() == eventType) {
                    return event;
                }
            }
            Thread.sleep(50);
        }
        return null;
    }

    // ============ 测试场景 ============

    @Test
    @DisplayName("1. 正常订阅：触发执行 → WebSocket 连接 → 接收节点/工作流事件")
    void normalSubscribe_shouldReceiveEvents() throws Exception {
        // 1. 创建 Agent
        Long agentId = createAgent("agent-ws-normal");

        // 2. 配置 MockNodeRunner：节点延迟 500ms，确保 WebSocket 有时间连接并接收事件
        mockNodeRunner.setBehavior("nodeA", MockNodeRunner.MockBehavior.builder()
                .delayMs(500)
                .output("mock output for ws test")
                .build());

        // 3. 创建并发布工作流（1 个节点）
        Long workflowId = createAndPublishWorkflow("wf-ws-normal",
                List.of(Map.of("nodeKey", "nodeA", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        // 4. 触发执行
        Long runId = triggerRun(workflowId, "test input for ws normal");

        // 5. 立即连接 WebSocket
        ConcurrentLinkedQueue<WebSocketEvent> events = new ConcurrentLinkedQueue<>();
        CountDownLatch closeLatch = new CountDownLatch(1);
        WebSocketSession session = connectWebSocket(runId, adminToken, events, closeLatch, 5000);

        assertTrue(session.isOpen(), "WebSocket 连接应建立成功");

        // 6. 等待工作流执行完成
        waitForRunStatus(runId, "SUCCESS", 10000);

        // 7. 等待事件到达（给 Pub/Sub 一点时间）
        Thread.sleep(1000);

        // 8. 关闭连接
        session.close(CloseStatus.NORMAL);

        // 9. 验证接收到事件
        assertFalse(events.isEmpty(), "应至少接收到一个事件");

        // 验证事件类型：应包含 RUN_FINISHED（工作流级事件）
        boolean hasRunFinished = events.stream()
                .anyMatch(e -> e.getEventType() == WebSocketEventType.RUN_FINISHED);
        assertTrue(hasRunFinished, "应接收到 RUN_FINISHED 事件，实际收到: "
                + events.stream().map(e -> e.getEventType().name()).toList());

        // 验证事件 runId 正确
        for (WebSocketEvent event : events) {
            if (event.getRunId() != null) {
                assertEquals(runId, event.getRunId(), "事件 runId 应匹配");
            }
        }
    }

    @Test
    @DisplayName("2. 权限校验：admin 触发的 run，developer 无法订阅（连接被关闭）")
    void permissionCheck_developerCannotSubscribeAdminRun() throws Exception {
        // 1. 创建 Agent 和工作流
        Long agentId = createAgent("agent-ws-perm");
        mockNodeRunner.setBehavior("nodePerm", MockNodeRunner.MockBehavior.success("perm test"));
        Long workflowId = createAndPublishWorkflow("wf-ws-perm",
                List.of(Map.of("nodeKey", "nodePerm", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        // 2. admin 触发执行
        Long runId = triggerRun(workflowId, "perm test input");

        // 等待 run 记录写入数据库
        Thread.sleep(300);

        // 3. developer 尝试连接 admin 触发的 run
        //    权限校验：triggeredBy(admin) != userId(developer)，连接应被关闭
        ConcurrentLinkedQueue<WebSocketEvent> events = new ConcurrentLinkedQueue<>();
        CountDownLatch closeLatch = new CountDownLatch(1);
        WebSocketSession session = connectWebSocket(runId, developerToken, events, closeLatch, 5000);

        // 4. 等待连接被关闭（POLICY_VIOLATION）
        boolean closed = closeLatch.await(3, TimeUnit.SECONDS);
        assertTrue(closed, "developer 连接应被服务端关闭（权限不足）");
        assertFalse(session.isOpen(), "developer 会话应已关闭");

        // 5. developer 不应接收到任何业务事件（最多只有欢迎消息，但权限不足会直接关闭）
        //    实际上权限不足时，afterConnectionEstablished 会立即 close，所以可能收到 0 个事件
    }

    @Test
    @DisplayName("3. 断线重连：连接 → 断开 → 重连 → replay → 接收缺失事件")
    void reconnect_replayShouldReceiveMissingEvents() throws Exception {
        // 1. 创建 Agent 和工作流
        Long agentId = createAgent("agent-ws-replay");
        mockNodeRunner.setBehavior("nodeReplay", MockNodeRunner.MockBehavior.success("replay test output"));
        Long workflowId = createAndPublishWorkflow("wf-ws-replay",
                List.of(Map.of("nodeKey", "nodeReplay", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        // 2. 触发执行
        Long runId = triggerRun(workflowId, "replay test input");

        // 3. 等待工作流执行完成（事件全部写入 Redis List 缓存）
        waitForRunStatus(runId, "SUCCESS", 10000);

        // 4. 第一次连接（模拟断线前的连接，然后立即关闭）
        ConcurrentLinkedQueue<WebSocketEvent> events1 = new ConcurrentLinkedQueue<>();
        CountDownLatch closeLatch1 = new CountDownLatch(1);
        WebSocketSession session1 = connectWebSocket(runId, adminToken, events1, closeLatch1, 5000);
        assertTrue(session1.isOpen());
        session1.close(CloseStatus.NORMAL);
        closeLatch1.await(2, TimeUnit.SECONDS);

        // 5. 第二次连接（模拟重连），发送 replay 请求补发缺失事件
        ConcurrentLinkedQueue<WebSocketEvent> events2 = new ConcurrentLinkedQueue<>();
        CountDownLatch closeLatch2 = new CountDownLatch(1);
        WebSocketSession session2 = connectWebSocket(runId, adminToken, events2, closeLatch2, 5000);
        assertTrue(session2.isOpen(), "重连应成功");

        // 6. 发送 replay 请求，lastEventSeq=0 表示补发所有缓存事件
        sendClientMessage(session2, Map.of(
                "type", "replay",
                "runId", runId,
                "lastEventSeq", 0
        ));

        // 7. 等待补发事件到达
        Thread.sleep(1500);

        // 8. 验证收到了补发的事件（应包含 RUN_STARTED 或 RUN_FINISHED）
        assertFalse(events2.isEmpty(), "重连后应通过 replay 接收到缓存事件");

        // 应收到 REPLAY_RESULT 事件
        WebSocketEvent replayResult = waitForEvent(events2, WebSocketEventType.REPLAY_RESULT, 2000);
        assertNotNull(replayResult, "应收到 REPLAY_RESULT 事件");

        // REPLAY_RESULT 的 payload 应包含 replayedCount
        Map<String, Object> payload = replayResult.getPayload();
        assertNotNull(payload);
        assertNotNull(payload.get("replayedCount"), "REPLAY_RESULT 应包含 replayedCount");

        // 9. 关闭连接
        session2.close(CloseStatus.NORMAL);
    }

    @Test
    @DisplayName("4. 多订阅者：两个客户端订阅同一 runId，都能收到事件")
    void multipleSubscribers_bothShouldReceiveEvents() throws Exception {
        // 1. 创建 Agent 和工作流
        Long agentId = createAgent("agent-ws-multi");
        mockNodeRunner.setBehavior("nodeMulti", MockNodeRunner.MockBehavior.builder()
                .delayMs(800)
                .output("multi subscriber output")
                .build());
        Long workflowId = createAndPublishWorkflow("wf-ws-multi",
                List.of(Map.of("nodeKey", "nodeMulti", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        // 2. 触发执行
        Long runId = triggerRun(workflowId, "multi subscriber test");

        // 3. 两个客户端同时连接（都用 admin token，因为 admin 是触发者）
        ConcurrentLinkedQueue<WebSocketEvent> events1 = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<WebSocketEvent> events2 = new ConcurrentLinkedQueue<>();
        CountDownLatch closeLatch1 = new CountDownLatch(1);
        CountDownLatch closeLatch2 = new CountDownLatch(1);

        WebSocketSession session1 = connectWebSocket(runId, adminToken, events1, closeLatch1, 5000);
        WebSocketSession session2 = connectWebSocket(runId, adminToken, events2, closeLatch2, 5000);

        assertTrue(session1.isOpen(), "客户端 1 连接应成功");
        assertTrue(session2.isOpen(), "客户端 2 连接应成功");

        // 4. 等待工作流执行完成
        waitForRunStatus(runId, "SUCCESS", 10000);

        // 5. 等待事件到达
        Thread.sleep(1000);

        // 6. 关闭两个连接
        session1.close(CloseStatus.NORMAL);
        session2.close(CloseStatus.NORMAL);

        // 7. 验证两个客户端都收到了事件
        assertFalse(events1.isEmpty(), "客户端 1 应接收到事件");
        assertFalse(events2.isEmpty(), "客户端 2 应接收到事件");

        // 两个客户端都应收到 RUN_FINISHED 事件
        boolean client1HasRunFinished = events1.stream()
                .anyMatch(e -> e.getEventType() == WebSocketEventType.RUN_FINISHED);
        boolean client2HasRunFinished = events2.stream()
                .anyMatch(e -> e.getEventType() == WebSocketEventType.RUN_FINISHED);
        assertTrue(client1HasRunFinished, "客户端 1 应收到 RUN_FINISHED 事件");
        assertTrue(client2HasRunFinished, "客户端 2 应收到 RUN_FINISHED 事件");
    }

    @Test
    @DisplayName("5. 心跳：发送 heartbeat → 收到 HEARTBEAT_ACK")
    void heartbeat_shouldReceiveAck() throws Exception {
        // 1. 创建一个 run 用于建立 WebSocket 连接
        Long agentId = createAgent("agent-ws-heartbeat");
        mockNodeRunner.setBehavior("nodeHeartbeat", MockNodeRunner.MockBehavior.success("heartbeat test"));
        Long workflowId = createAndPublishWorkflow("wf-ws-heartbeat",
                List.of(Map.of("nodeKey", "nodeHeartbeat", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        Long runId = triggerRun(workflowId, "heartbeat test input");

        // 等待 run 写入数据库
        Thread.sleep(300);

        // 2. 连接 WebSocket
        ConcurrentLinkedQueue<WebSocketEvent> events = new ConcurrentLinkedQueue<>();
        CountDownLatch closeLatch = new CountDownLatch(1);
        WebSocketSession session = connectWebSocket(runId, adminToken, events, closeLatch, 5000);
        assertTrue(session.isOpen(), "WebSocket 连接应建立成功");

        // 3. 发送 heartbeat 消息
        sendClientMessage(session, Map.of("type", "heartbeat"));

        // 4. 等待接收 HEARTBEAT_ACK 事件
        WebSocketEvent ackEvent = waitForEvent(events, WebSocketEventType.HEARTBEAT_ACK, 3000);

        // 5. 验证收到了 HEARTBEAT_ACK
        assertNotNull(ackEvent, "应收到 HEARTBEAT_ACK 事件");
        assertNotNull(ackEvent.getPayload(), "HEARTBEAT_ACK 应有 payload");
        assertNotNull(ackEvent.getPayload().get("timestamp"), "HEARTBEAT_ACK payload 应包含 timestamp");

        // 6. 关闭连接
        session.close(CloseStatus.NORMAL);
    }

    @Test
    @DisplayName("6. 无效 token：握手被拒绝（连接失败）")
    void invalidToken_handshakeShouldBeRejected() throws Exception {
        // 1. 创建一个 run（仅为了拿到合法 runId）
        Long agentId = createAgent("agent-ws-invalid-token");
        mockNodeRunner.setBehavior("nodeInvalid", MockNodeRunner.MockBehavior.success("invalid token test"));
        Long workflowId = createAndPublishWorkflow("wf-ws-invalid-token",
                List.of(Map.of("nodeKey", "nodeInvalid", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        Long runId = triggerRun(workflowId, "invalid token test");

        // 等待 run 写入数据库
        Thread.sleep(300);

        // 2. 用无效 token 尝试连接 WebSocket
        ConcurrentLinkedQueue<WebSocketEvent> events = new ConcurrentLinkedQueue<>();
        CountDownLatch closeLatch = new CountDownLatch(1);

        // 无效 token 应导致握手失败（HTTP 401），doHandshake 会抛异常或返回的 session 已关闭
        assertThrows(Exception.class, () -> {
            connectWebSocket(runId, "invalid.token.value", events, closeLatch, 5000);
        }, "无效 token 应导致 WebSocket 握手失败");

        // 3. 验证没有事件被接收（握手失败，连接未建立）
        assertTrue(events.isEmpty(), "握手失败不应接收到任何事件");
    }
}
