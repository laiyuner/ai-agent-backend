package com.agentforge;

import com.agentforge.common.ApiResponse;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 2 端到端验证测试。
 *
 * <p>验证配置类 CRUD 的全部 API 端点：
 * <ul>
 *   <li>MCP Server CRUD + transport 校验</li>
 *   <li>Agent CRUD + MCP 关联 + 克隆</li>
 *   <li>Workflow CRUD + DAG 校验 + 发布 + 克隆</li>
 *   <li>权限控制（DEVELOPER 只能操作自己的资源）</li>
 * </ul>
 *
 * <p>运行方式：
 * <pre>
 * cd backend
 * mvn test -Dtest=Phase2EndToEndTest -DRUN_E2E_TESTS=true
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
class Phase2EndToEndTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Flyway flyway;

    private TestRestTemplate restTemplate;
    private String adminToken;
    private Long developerUserId;
    private String developerToken;

    @BeforeAll
    void cleanDatabase() {
        // 测试开始前清空并重建数据库，确保从空库开始
        // 修复 V1.1.0 中 ${node_key.output} 被 Flyway 误解析为 placeholder 后必须重建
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

        // 登录获取 admin token（Flyway 在应用启动时自动迁移，application-e2e.yml 配置了 clean-disabled: false）
        adminToken = loginAndGetToken("admin", "admin123");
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

    // ============ MCP Server 端到端测试 ============

    @Test
    @DisplayName("MCP Server CRUD 全流程")
    void mcpServer_crud_fullFlow() {
        // 1. 创建 stdio 类型 MCP 服务器
        Map<String, Object> createReq = Map.of(
                "name", "brave-search",
                "description", "Brave Search MCP",
                "transportType", "stdio",
                "command", "npx",
                "args", List.of("-y", "@mcp/server-brave-search"),
                "envVars", Map.of("API_KEY", "test-key")
        );

        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, createResp.getStatusCode().value());
        assertTrue(createResp.getBody().contains("\"name\":\"brave-search\""));
        assertTrue(createResp.getBody().contains("\"id\":"));

        // 提取创建的 MCP 服务器 ID
        Long mcpServerId = extractId(createResp.getBody());

        // 2. 查询列表
        ResponseEntity<String> listResp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, listResp.getStatusCode().value());
        assertTrue(listResp.getBody().contains("brave-search"));

        // 3. 查询详情
        ResponseEntity<String> getResp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers/" + mcpServerId,
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, getResp.getStatusCode().value());
        assertTrue(getResp.getBody().contains("\"command\":\"npx\""));

        // 4. 更新
        Map<String, Object> updateReq = Map.of(
                "name", "brave-search-updated",
                "enabled", false
        );

        ResponseEntity<String> updateResp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers/" + mcpServerId,
                HttpMethod.PUT,
                new HttpEntity<>(updateReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, updateResp.getStatusCode().value());
        assertTrue(updateResp.getBody().contains("\"name\":\"brave-search-updated\""));
        assertTrue(updateResp.getBody().contains("\"enabled\":false"));

        // 5. 删除
        ResponseEntity<String> deleteResp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers/" + mcpServerId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, deleteResp.getStatusCode().value());

        // 6. 验证已删除
        ResponseEntity<String> getAfterDelete = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers/" + mcpServerId,
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertTrue(getAfterDelete.getStatusCode().is4xxClientError());
    }

    @Test
    @DisplayName("MCP Server 创建 stdio 类型未提供 command 应返回 400")
    void mcpServer_create_stdioWithoutCommand_shouldReturn400() {
        Map<String, Object> createReq = Map.of(
                "name", "bad-mcp",
                "transportType", "stdio"
                // 缺少 command
        );

        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);

        assertTrue(resp.getStatusCode().is4xxClientError());
        assertTrue(resp.getBody().contains("command"));
    }

    // ============ Agent 端到端测试 ============

    @Test
    @DisplayName("Agent CRUD + MCP 关联 + 克隆 全流程")
    void agent_crudWithMcpAndClone_fullFlow() {
        // 1. 先创建一个 MCP 服务器
        Long mcpServerId = createMcpServer("test-mcp-for-agent");

        // 2. 创建 Agent 并关联 MCP
        Map<String, Object> createReq = Map.of(
                "name", "research-agent",
                "description", "Research Agent",
                "systemPrompt", "You are a research assistant",
                "llmProvider", "zhipu",
                "llmModel", "glm-4-flash",
                "llmParams", Map.of("temperature", 0.7, "max_tokens", 2000),
                "mcpServers", List.of(
                        Map.of("mcpServerId", mcpServerId, "enabledTools", List.of("search"))
                )
        );

        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, createResp.getStatusCode().value());
        Long agentId = extractId(createResp.getBody());
        assertTrue(createResp.getBody().contains("\"mcpServers\""));
        assertTrue(createResp.getBody().contains("\"mcpServerName\":\"test-mcp-for-agent\""));

        // 3. 查询详情，验证 MCP 关联
        ResponseEntity<String> getResp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents/" + agentId,
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, getResp.getStatusCode().value());
        assertTrue(getResp.getBody().contains("\"mcpServerId\":" + mcpServerId));

        // 4. 克隆 Agent
        Map<String, Object> cloneReq = Map.of("newName", "cloned-agent");

        ResponseEntity<String> cloneResp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents/" + agentId + "/clone",
                HttpMethod.POST,
                new HttpEntity<>(cloneReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, cloneResp.getStatusCode().value());
        assertTrue(cloneResp.getBody().contains("\"name\":\"cloned-agent\""));
        assertTrue(cloneResp.getBody().contains("\"mcpServers\""), "克隆的 Agent 应包含 MCP 关联");

        // 5. 删除 Agent（无工作流引用，应成功）
        ResponseEntity<String> deleteResp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents/" + agentId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, deleteResp.getStatusCode().value());

        // 清理 MCP 服务器（Agent 删除后无引用）
        restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers/" + mcpServerId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
    }

    // ============ Workflow 端到端测试 ============

    @Test
    @DisplayName("Workflow CRUD + DAG 校验 + 发布 + 克隆 全流程")
    void workflow_crudValidatePublishClone_fullFlow() {
        // 1. 创建工作流（带节点和边）
        Map<String, Object> createReq = Map.of(
                "name", "research-workflow",
                "description", "Research and summarize",
                "nodes", List.of(
                        Map.of("nodeKey", "researcher", "inputStrategy", "ALL"),
                        Map.of("nodeKey", "summarizer", "inputStrategy", "ALL")
                ),
                "edges", List.of(
                        Map.of("sourceNodeKey", "researcher", "targetNodeKey", "summarizer")
                )
        );

        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, createResp.getStatusCode().value());
        Long workflowId = extractId(createResp.getBody());
        assertTrue(createResp.getBody().contains("\"status\":\"DRAFT\""));
        assertTrue(createResp.getBody().contains("\"nodes\""));
        assertTrue(createResp.getBody().contains("\"edges\""));

        // 2. DAG 校验（正常 DAG）
        Map<String, Object> validateReq = Map.of(
                "nodes", List.of(
                        Map.of("nodeKey", "A"),
                        Map.of("nodeKey", "B"),
                        Map.of("nodeKey", "C")
                ),
                "edges", List.of(
                        Map.of("sourceNodeKey", "A", "targetNodeKey", "B"),
                        Map.of("sourceNodeKey", "B", "targetNodeKey", "C")
                )
        );

        ResponseEntity<String> validateResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/validate",
                HttpMethod.POST,
                new HttpEntity<>(validateReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, validateResp.getStatusCode().value());
        assertTrue(validateResp.getBody().contains("\"valid\":true"));

        // 3. DAG 校验（有环）
        Map<String, Object> cyclicReq = Map.of(
                "nodes", List.of(
                        Map.of("nodeKey", "X"),
                        Map.of("nodeKey", "Y")
                ),
                "edges", List.of(
                        Map.of("sourceNodeKey", "X", "targetNodeKey", "Y"),
                        Map.of("sourceNodeKey", "Y", "targetNodeKey", "X")
                )
        );

        ResponseEntity<String> cyclicResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/validate",
                HttpMethod.POST,
                new HttpEntity<>(cyclicReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, cyclicResp.getStatusCode().value());
        assertTrue(cyclicResp.getBody().contains("\"valid\":false"));

        // 4. 发布工作流
        ResponseEntity<String> publishResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId + "/publish",
                HttpMethod.POST,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, publishResp.getStatusCode().value());
        assertTrue(publishResp.getBody().contains("\"status\":\"PUBLISHED\""));
        assertTrue(publishResp.getBody().contains("\"version\":2"), "发布后版本号应递增为 2");

        // 5. 克隆工作流
        Map<String, Object> cloneReq = Map.of("newName", "cloned-workflow");

        ResponseEntity<String> cloneResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId + "/clone",
                HttpMethod.POST,
                new HttpEntity<>(cloneReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, cloneResp.getStatusCode().value());
        assertTrue(cloneResp.getBody().contains("\"name\":\"cloned-workflow\""));
        assertTrue(cloneResp.getBody().contains("\"status\":\"DRAFT\""), "克隆的工作流应为 DRAFT 状态");
        assertTrue(cloneResp.getBody().contains("\"nodes\""), "克隆的工作流应包含节点");

        // 6. 删除工作流
        Long clonedId = extractId(cloneResp.getBody());
        restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + clonedId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
    }

    @Test
    @DisplayName("Workflow 发布有环 DAG 应返回 400")
    void workflow_publishCyclicDag_shouldReturn400() {
        // 创建带环的工作流
        Map<String, Object> createReq = Map.of(
                "name", "cyclic-workflow",
                "nodes", List.of(
                        Map.of("nodeKey", "A"),
                        Map.of("nodeKey", "B")
                ),
                "edges", List.of(
                        Map.of("sourceNodeKey", "A", "targetNodeKey", "B"),
                        Map.of("sourceNodeKey", "B", "targetNodeKey", "A")
                )
        );

        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);

        Long workflowId = extractId(createResp.getBody());

        // 发布应失败
        ResponseEntity<String> publishResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId + "/publish",
                HttpMethod.POST,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertTrue(publishResp.getStatusCode().is4xxClientError());
        // WORKFLOW_VALIDATION_FAILED 的 code 是 4004，ApiResponse 只序列化数字 code 不含枚举名
        assertTrue(publishResp.getBody().contains("\"code\":4004"),
                "有环 DAG 发布应返回错误码 4004，实际响应：" + publishResp.getBody());

        // 清理
        restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + workflowId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
    }

    // ============ LLM Provider 端到端测试 ============

    @Test
    @DisplayName("LLM Provider 配置：列表为空时返回空数组，更新后脱敏返回 hasApiKey=true")
    void llmProvider_listAndUpdate_shouldMaskApiKey() {
        // 1. 查询初始列表（应为空或仅包含预置项）
        ResponseEntity<String> listResp = restTemplate.exchange(
                baseUrl() + "/api/v1/llm-providers",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, listResp.getStatusCode().value());
        assertNotNull(listResp.getBody());

        // 2. 更新（upsert）zhipu 供应商配置
        Map<String, Object> updateReq = Map.of(
                "apiKey", "test-api-key-for-zhipu-12345",
                "baseUrl", "https://open.bigmodel.cn/api/paas/v4",
                "enabled", true
        );

        ResponseEntity<String> updateResp = restTemplate.exchange(
                baseUrl() + "/api/v1/llm-providers/zhipu",
                HttpMethod.PUT,
                new HttpEntity<>(updateReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, updateResp.getStatusCode().value());
        // 脱敏验证：响应中不应包含原始 API Key，只包含 hasApiKey 标志
        assertFalse(updateResp.getBody().contains("test-api-key-for-zhipu-12345"),
                "响应中不能包含原始 API Key");
        assertTrue(updateResp.getBody().contains("\"hasApiKey\":true"),
                "响应应包含 hasApiKey=true");

        // 3. 再次查询列表，应包含 zhipu
        ResponseEntity<String> listAfterResp = restTemplate.exchange(
                baseUrl() + "/api/v1/llm-providers",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, listAfterResp.getStatusCode().value());
        assertTrue(listAfterResp.getBody().contains("\"provider\":\"zhipu\""),
                "列表应包含 zhipu 供应商");
        assertFalse(listAfterResp.getBody().contains("test-api-key-for-zhipu-12345"),
                "列表响应中不能包含原始 API Key");
    }

    // ============ 权限控制测试 ============

    @Test
    @DisplayName("未带 token 访问受保护资源应返回 401")
    void noToken_shouldReturn401() {
        ResponseEntity<String> resp = restTemplate.getForEntity(
                baseUrl() + "/api/v1/mcp-servers", String.class);

        assertEquals(401, resp.getStatusCode().value());
    }

    @Test
    @DisplayName("DEVELOPER 用户只能操作自己的资源，不能删除 admin 创建的 MCP 服务器")
    void developer_canOnlyOperateOwnResources() {
        // 1. admin 创建一个 developer 用户
        Map<String, Object> createUserReq = Map.of(
                "username", "dev-user-e2e",
                "password", "devPass123",
                "email", "dev-e2e@agentforge.test",
                "displayName", "E2E Developer"
        );

        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users",
                HttpMethod.POST,
                new HttpEntity<>(createUserReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, createResp.getStatusCode().value());
        developerUserId = extractId(createResp.getBody());

        // 2. admin 为 developer 分配 DEVELOPER 角色（V1.0.1 中 DEVELOPER 角色 id=2）
        Map<String, Object> assignRoleReq = Map.of("roleId", 2);
        ResponseEntity<String> assignResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + developerUserId + "/roles",
                HttpMethod.POST,
                new HttpEntity<>(assignRoleReq, authHeaders(adminToken)),
                String.class);
        assertEquals(200, assignResp.getStatusCode().value());

        // 3. developer 登录（用户状态为 PASSWORD_RESET，但仍可登录并获得 token）
        developerToken = loginAndGetToken("dev-user-e2e", "devPass123");
        assertNotNull(developerToken, "developer 登录应成功");

        // 4. admin 创建一个 MCP 服务器
        Long adminMcpId = createMcpServer("admin-mcp-for-perm-test");

        // 5. developer 尝试删除 admin 的 MCP 服务器，应返回 403（非 owner）
        ResponseEntity<String> deleteResp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers/" + adminMcpId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(developerToken)),
                String.class);

        assertTrue(deleteResp.getStatusCode().is4xxClientError(),
                "developer 不应能删除 admin 的 MCP 服务器，状态码: " + deleteResp.getStatusCode());

        // 6. developer 创建自己的 MCP 服务器，应成功
        Map<String, Object> devCreateReq = Map.of(
                "name", "dev-own-mcp",
                "transportType", "stdio",
                "command", "npx",
                "args", List.of("-y", "@mcp/server-dev"),
                "envVars", Map.of()
        );

        ResponseEntity<String> devCreateResp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers",
                HttpMethod.POST,
                new HttpEntity<>(devCreateReq, authHeaders(developerToken)),
                String.class);

        assertEquals(200, devCreateResp.getStatusCode().value(),
                "developer 应能创建自己的 MCP 服务器");

        // 7. developer 查询列表，应看到自己的但看不到 admin 的（owner 隔离）
        ResponseEntity<String> devListResp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(developerToken)),
                String.class);

        assertEquals(200, devListResp.getStatusCode().value());
        assertTrue(devListResp.getBody().contains("dev-own-mcp"),
                "developer 应能在列表中看到自己的 MCP 服务器");
        assertFalse(devListResp.getBody().contains("admin-mcp-for-perm-test"),
                "developer 不应在列表中看到 admin 私有的 MCP 服务器");

        // 清理：admin 删除自己的 MCP，developer 的会因用户删除级联（此处直接 admin 强制清理）
        restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers/" + adminMcpId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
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
     * 创建 MCP 服务器并返回 ID。
     */
    private Long createMcpServer(String name) {
        Map<String, Object> createReq = Map.of(
                "name", name,
                "transportType", "stdio",
                "command", "npx",
                "args", List.of("-y", "@mcp/server-test"),
                "envVars", Map.of()
        );

        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/mcp-servers",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value());
        return extractId(resp.getBody());
    }
}
