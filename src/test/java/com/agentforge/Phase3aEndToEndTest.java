package com.agentforge;

import com.agentforge.common.ApiResponse;
import com.agentforge.run.engine.MockNodeRunner;
import com.agentforge.user.dto.LoginRequest;
import com.agentforge.user.dto.LoginResponse;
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
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 3a 端到端验证测试：工作流执行引擎。
 *
 * <p>验证工作流执行的核心场景：
 * <ul>
 *   <li>单节点工作流执行成功</li>
 *   <li>执行失败（节点配置为失败）</li>
 *   <li>终止执行（多层级 DAG 终止）</li>
 *   <li>菱形 DAG 并发执行</li>
 *   <li>DRAFT 工作流不能执行（错误码 5104）</li>
 *   <li>查询执行历史分页</li>
 * </ul>
 *
 * <p>运行方式：
 * <pre>
 * cd backend
 * mvn test -Dtest=Phase3aEndToEndTest -DRUN_E2E_TESTS=true
 * </pre>
 *
 * <p>前提条件：
 * <ul>
 *   <li>VM 192.168.98.146 上的 PostgreSQL/Redis 已启动且本机可访问</li>
 *   <li>数据库 ai_agent 已创建（Flyway 会自动迁移）</li>
 *   <li>本测试会清空并重建数据库，请勿在生产库上运行</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
@TestPropertySource(properties = {
        "agentforge.rate-limit.enabled=false"
})
@EnabledIfEnvironmentVariable(
        named = "RUN_E2E_TESTS", matches = "true",
        disabledReason = "需要真实 VM 上的 PostgreSQL/Redis，且显式设置 RUN_E2E_TESTS=true 才运行"
)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase3aEndToEndTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Flyway flyway;

    @Autowired
    private MockNodeRunner mockNodeRunner;

    private TestRestTemplate restTemplate;
    private String adminToken;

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
    }

    private String baseUrl() {
        return "http://localhost:" + port;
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

    // ============ 测试场景 ============

    @Test
    @DisplayName("1. 单节点工作流执行成功")
    void singleNodeWorkflow_executionSuccess() {
        // 1. 创建 Agent
        Long agentId = createAgent("agent-single-success");

        // 2. 配置 MockNodeRunner：节点 nodeA 成功输出
        mockNodeRunner.setBehavior("nodeA", MockNodeRunner.MockBehavior.builder()
                .delayMs(100)
                .output("mock output from A")
                .build());

        // 3. 创建并发布工作流（1 个节点）
        Long workflowId = createAndPublishWorkflow("wf-single-success",
                List.of(Map.of("nodeKey", "nodeA", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        // 4. 触发执行
        Long runId = triggerRun(workflowId, "test input");
        assertNotNull(runId, "runId 不应为空");

        // 5. 轮询等待执行完成
        String runDetail = waitForRunStatus(runId, "SUCCESS", 10000);

        // 6. 验证 nodeRuns 含 1 个 SUCCESS 节点
        Map<String, Object> data = extractData(runDetail);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodeRuns = (List<Map<String, Object>>) data.get("nodeRuns");
        assertNotNull(nodeRuns, "nodeRuns 不应为空");
        assertEquals(1, nodeRuns.size(), "应有 1 个节点执行记录");
        assertEquals("SUCCESS", nodeRuns.get(0).get("status"), "节点状态应为 SUCCESS");
        assertEquals("nodeA", nodeRuns.get(0).get("nodeKey"), "节点 key 应为 nodeA");
    }

    @Test
    @DisplayName("2. 执行失败：节点配置为失败")
    void singleNodeWorkflow_executionFailed() {
        // 1. 创建 Agent
        Long agentId = createAgent("agent-fail-test");

        // 2. 配置 MockNodeRunner：节点 failNode 总是失败
        mockNodeRunner.setBehavior("failNode", MockNodeRunner.MockBehavior.fail("模拟执行失败"));

        // 3. 创建并发布工作流
        Long workflowId = createAndPublishWorkflow("wf-fail-test",
                List.of(Map.of("nodeKey", "failNode", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        // 4. 触发执行
        Long runId = triggerRun(workflowId, "test input for failure");

        // 5. 轮询直到 FAILED
        String runDetail = waitForRunStatus(runId, "FAILED", 10000);

        // 6. 验证 errorMsg 非空
        Map<String, Object> data = extractData(runDetail);
        Object errorMsg = data.get("errorMsg");
        assertNotNull(errorMsg, "errorMsg 不应为空");
        assertTrue(errorMsg.toString().contains("模拟执行失败"),
                "errorMsg 应包含失败原因，实际: " + errorMsg);
    }

    @Test
    @DisplayName("3. 终止执行：多层级 DAG 终止")
    void terminateExecution() {
        // 1. 创建 Agent
        Long agentId = createAgent("agent-terminate-test");

        // 2. 配置 MockNodeRunner：nodeA 延迟 2000ms，nodeB 快速成功
        //    使用 2 层 DAG（A -> B），终止标志在层间检查时生效
        mockNodeRunner.setBehavior("nodeA", MockNodeRunner.MockBehavior.builder()
                .delayMs(2000)
                .output("output from A")
                .build());
        mockNodeRunner.setBehavior("nodeB", MockNodeRunner.MockBehavior.success("output from B"));

        // 3. 创建并发布工作流（A -> B）
        Long workflowId = createAndPublishWorkflow("wf-terminate-test",
                List.of(
                        Map.of("nodeKey", "nodeA", "agentId", agentId, "inputStrategy", "ALL"),
                        Map.of("nodeKey", "nodeB", "agentId", agentId, "inputStrategy", "ALL")
                ),
                List.of(Map.of("sourceNodeKey", "nodeA", "targetNodeKey", "nodeB")));

        // 4. 触发执行
        Long runId = triggerRun(workflowId, "test input for terminate");

        // 5. 等待状态变为 RUNNING（确保调度器已启动并注册终止标志容器）
        waitForRunStatus(runId, "RUNNING", 5000);

        // 6. 立即发送终止请求
        ResponseEntity<String> terminateResp = restTemplate.exchange(
                baseUrl() + "/api/v1/runs/" + runId + "/terminate",
                HttpMethod.POST,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, terminateResp.getStatusCode().value(), "终止请求应返回 200");

        // 7. 轮询直到 TERMINATED
        String runDetail = waitForRunStatus(runId, "TERMINATED", 10000);

        // 8. 验证状态
        Map<String, Object> data = extractData(runDetail);
        assertEquals("TERMINATED", data.get("status"), "工作流状态应为 TERMINATED");
    }

    @Test
    @DisplayName("4. 菱形 DAG 并发执行")
    void diamondDag_concurrentExecution() {
        // 1. 创建 4 个 Agent
        Long agentA = createAgent("agent-diamond-A");
        Long agentB = createAgent("agent-diamond-B");
        Long agentC = createAgent("agent-diamond-C");
        Long agentD = createAgent("agent-diamond-D");

        // 2. 配置 MockNodeRunner：所有节点成功
        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.success("output A"));
        mockNodeRunner.setBehavior("B", MockNodeRunner.MockBehavior.success("output B"));
        mockNodeRunner.setBehavior("C", MockNodeRunner.MockBehavior.success("output C"));
        mockNodeRunner.setBehavior("D", MockNodeRunner.MockBehavior.success("output D"));

        // 3. 创建并发布菱形 DAG 工作流（A->B, A->C, B->D, C->D）
        Long workflowId = createAndPublishWorkflow("wf-diamond-dag",
                List.of(
                        Map.of("nodeKey", "A", "agentId", agentA, "inputStrategy", "ALL"),
                        Map.of("nodeKey", "B", "agentId", agentB, "inputStrategy", "ALL"),
                        Map.of("nodeKey", "C", "agentId", agentC, "inputStrategy", "ALL"),
                        Map.of("nodeKey", "D", "agentId", agentD, "inputStrategy", "ALL")
                ),
                List.of(
                        Map.of("sourceNodeKey", "A", "targetNodeKey", "B"),
                        Map.of("sourceNodeKey", "A", "targetNodeKey", "C"),
                        Map.of("sourceNodeKey", "B", "targetNodeKey", "D"),
                        Map.of("sourceNodeKey", "C", "targetNodeKey", "D")
                ));

        // 4. 触发执行
        Long runId = triggerRun(workflowId, "test input for diamond DAG");

        // 5. 轮询等待 SUCCESS
        String runDetail = waitForRunStatus(runId, "SUCCESS", 10000);

        // 6. 验证 4 个 nodeRuns 都是 SUCCESS
        Map<String, Object> data = extractData(runDetail);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodeRuns = (List<Map<String, Object>>) data.get("nodeRuns");
        assertNotNull(nodeRuns, "nodeRuns 不应为空");
        assertEquals(4, nodeRuns.size(), "应有 4 个节点执行记录");
        for (Map<String, Object> nodeRun : nodeRuns) {
            assertEquals("SUCCESS", nodeRun.get("status"),
                    "节点 " + nodeRun.get("nodeKey") + " 状态应为 SUCCESS");
        }
    }

    @Test
    @DisplayName("5. DRAFT 工作流不能执行，应返回错误码 5104")
    void draftWorkflow_cannotExecute() {
        // 1. 创建 Agent
        Long agentId = createAgent("agent-draft-test");

        // 2. 创建工作流但不发布（保持 DRAFT 状态）
        Long workflowId = createWorkflow("wf-draft-test",
                List.of(Map.of("nodeKey", "nodeA", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        // 3. 尝试触发执行
        Map<String, Object> runReq = Map.of("input", "test input");
        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId + "/runs",
                HttpMethod.POST,
                new HttpEntity<>(runReq, authHeaders(adminToken)),
                String.class);

        // 4. 验证返回 4xx，code=5104（WORKFLOW_NOT_PUBLISHED）
        assertTrue(resp.getStatusCode().is4xxClientError(),
                "DRAFT 工作流执行应返回 4xx，实际: " + resp.getStatusCode());
        assertNotNull(resp.getBody(), "响应体不应为空");
        assertTrue(resp.getBody().contains("\"code\":5104"),
                "应返回错误码 5104（WORKFLOW_NOT_PUBLISHED），实际响应: " + resp.getBody());
    }

    @Test
    @DisplayName("6. 查询执行历史分页")
    void queryRunHistory_pagination() {
        // 1. 创建 Agent 和工作流
        Long agentId = createAgent("agent-history-test");

        mockNodeRunner.setBehavior("histNode", MockNodeRunner.MockBehavior.success("history output"));

        Long workflowId = createAndPublishWorkflow("wf-history-test",
                List.of(Map.of("nodeKey", "histNode", "agentId", agentId, "inputStrategy", "ALL")),
                List.of());

        // 2. 执行多个工作流（3 次）
        List<Long> runIds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Long runId = triggerRun(workflowId, "history test input " + i);
            runIds.add(runId);
        }

        // 3. 等待所有执行完成
        for (Long runId : runIds) {
            waitForRunStatus(runId, "SUCCESS", 10000);
        }

        // 4. 查询执行历史分页
        ResponseEntity<String> listResp = restTemplate.exchange(
                baseUrl() + "/api/v1/runs?page=1&size=10",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, listResp.getStatusCode().value());
        assertNotNull(listResp.getBody(), "响应体不应为空");

        // 5. 验证返回列表和 total
        Map<String, Object> data = extractData(listResp.getBody());
        Object total = data.get("total");
        assertNotNull(total, "total 不应为空");
        assertTrue(((Number) total).longValue() >= 3,
                "total 应至少为 3（本测试创建了 3 次执行），实际: " + total);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("items");
        assertNotNull(items, "items 不应为空");
        assertFalse(items.isEmpty(), "items 列表不应为空");
    }

    // ============ 辅助方法 ============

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
     * 从 ApiResponse 响应中提取 data 字段。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> extractData(String json) {
        try {
            Map<String, Object> map = objectMapper.readValue(json, Map.class);
            Object data = map.get("data");
            if (data instanceof Map) {
                return (Map<String, Object>) data;
            }
            fail("响应中无 data 字段或类型不符: " + json);
            return null;
        } catch (Exception e) {
            fail("JSON 解析失败: " + e.getMessage() + "\n响应: " + json);
            return null;
        }
    }

    /**
     * 创建 Agent 并返回 ID。
     */
    private Long createAgent(String name) {
        Map<String, Object> createReq = Map.of(
                "name", name,
                "description", "Test agent for e2e",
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

        // 发布工作流
        ResponseEntity<String> publishResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId + "/publish",
                HttpMethod.POST,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, publishResp.getStatusCode().value(), "发布工作流应返回 200: " + publishResp.getBody());
        assertTrue(publishResp.getBody().contains("\"status\":\"PUBLISHED\""),
                "发布后状态应为 PUBLISHED: " + publishResp.getBody());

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
     *
     * <p>每 200ms 轮询一次 GET /api/v1/runs/{runId}，直到 status 匹配或超时。
     *
     * @param runId           执行记录 ID
     * @param expectedStatus  期望状态（SUCCESS / FAILED / TERMINATED / RUNNING）
     * @param timeoutMs       超时时间（毫秒）
     * @return 匹配状态时的响应体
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
}
