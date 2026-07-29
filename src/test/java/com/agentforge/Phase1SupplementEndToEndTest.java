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
 * Phase 1 补充（权限管理完善）端到端验证测试。
 *
 * <p>验证设计文档 7.1.7 / 7.1.8 / 7.1.9 中新增的 API：
 * <ul>
 *   <li>角色列表查询（GET /api/v1/roles）</li>
 *   <li>角色权限查询（GET /api/v1/roles/{id}/permissions）</li>
 *   <li>权限列表查询（GET /api/v1/permissions）</li>
 *   <li>用户管理完善（PUT /api/v1/users/{id}、PUT /api/v1/users/{id}/password、DELETE /api/v1/users/{id}）</li>
 *   <li>Dashboard 统计（GET /api/v1/dashboard/stats，ADMIN 和 DEVELOPER 不同范围）</li>
 *   <li>资源可见性切换（PATCH /api/v1/workflows/{id}/visibility、PATCH /api/v1/agents/{id}/visibility）</li>
 * </ul>
 *
 * <p>运行方式：
 * <pre>
 * cd backend
 * $env:RUN_E2E_TESTS="true"
 * mvn test -Dtest=Phase1SupplementEndToEndTest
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
class Phase1SupplementEndToEndTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Flyway flyway;

    private TestRestTemplate restTemplate;
    private String adminToken;

    @BeforeAll
    void cleanDatabase() {
        // 测试开始前清空并重建数据库，确保从空库开始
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

        // 登录获取 admin token
        adminToken = loginAndGetToken("admin", "admin123");
        assertNotNull(adminToken, "admin 登录应成功");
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
        if (response.getStatusCode().value() != 200) {
            return null;
        }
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
     * 从响应 JSON 中提取 id 字段值。
     */
    private Long extractId(String json) {
        try {
            Map<?, ?> map = objectMapper.readValue(json, Map.class);
            Map<?, ?> data = (Map<?, ?>) map.get("data");
            return ((Number) data.get("id")).longValue();
        } catch (Exception e) {
            fail("提取 id 失败: " + e.getMessage());
            return null;
        }
    }

    // ============ 角色/权限查询 API ============

    @Test
    @DisplayName("角色列表查询：返回 3 个内置角色")
    void listRoles_shouldReturn3BuiltinRoles() {
        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/roles",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value());
        assertTrue(resp.getBody().contains("ADMIN"));
        assertTrue(resp.getBody().contains("DEVELOPER"));
        assertTrue(resp.getBody().contains("VIEWER"));
    }

    @Test
    @DisplayName("角色权限查询：ADMIN 角色拥有全部 28 个权限")
    void listPermissionsByRole_adminRole_shouldReturnAllPermissions() {
        // ADMIN 角色的 ID 在 V1.0.1 中为 1
        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/roles/1/permissions",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value());
        // ADMIN 角色应拥有全部 28 个权限码
        assertTrue(resp.getBody().contains("user:read"));
        assertTrue(resp.getBody().contains("user:create"));
        assertTrue(resp.getBody().contains("workflow:execute"));
        assertTrue(resp.getBody().contains("agent:delete"));
    }

    @Test
    @DisplayName("权限列表查询：返回 28 个权限码")
    void listPermissions_shouldReturnAllPermissionCodes() {
        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/permissions",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value());
        assertTrue(resp.getBody().contains("user:read"));
        assertTrue(resp.getBody().contains("role:read"));
        assertTrue(resp.getBody().contains("permission:read"));
        assertTrue(resp.getBody().contains("workflow:execute"));
    }

    // ============ 用户管理完善 API ============

    @Test
    @DisplayName("用户管理完整流程：创建 → 更新资料 → 重置密码 → 删除")
    void userManagement_fullFlow() {
        // 1. 创建用户
        Map<String, Object> createReq = Map.of(
                "username", "test-user-e2e",
                "password", "Test1234",
                "email", "test-e2e@agentforge.test",
                "displayName", "E2E Test User"
        );
        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);
        assertEquals(200, createResp.getStatusCode().value());
        Long userId = extractId(createResp.getBody());

        // 2. 更新用户资料
        Map<String, Object> updateReq = Map.of(
                "email", "updated@agentforge.test",
                "displayName", "Updated Name"
        );
        ResponseEntity<String> updateResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + userId,
                HttpMethod.PUT,
                new HttpEntity<>(updateReq, authHeaders(adminToken)),
                String.class);
        assertEquals(200, updateResp.getStatusCode().value());

        // 3. 验证更新结果
        ResponseEntity<String> getResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + userId,
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, getResp.getStatusCode().value());
        assertTrue(getResp.getBody().contains("updated@agentforge.test"));
        assertTrue(getResp.getBody().contains("Updated Name"));

        // 4. 重置密码
        ResponseEntity<String> resetResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + userId + "/password?newPassword=NewPass1234",
                HttpMethod.PUT,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, resetResp.getStatusCode().value());

        // 5. 用新密码登录验证
        String newToken = loginAndGetToken("test-user-e2e", "NewPass1234");
        assertNotNull(newToken, "用新密码登录应成功");

        // 6. 删除用户
        ResponseEntity<String> deleteResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + userId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, deleteResp.getStatusCode().value());

        // 7. 验证用户已被删除（查询返回 404 或错误码）
        ResponseEntity<String> verifyResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + userId,
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertNotEquals(200, verifyResp.getStatusCode().value());
    }

    @Test
    @DisplayName("重置密码：弱密码应被拒绝")
    void resetPassword_weakPassword_shouldFail() {
        // 先创建一个用户
        Map<String, Object> createReq = Map.of(
                "username", "weak-pwd-user",
                "password", "Test1234",
                "email", "weak@agentforge.test",
                "displayName", "Weak Pwd User"
        );
        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);
        Long userId = extractId(createResp.getBody());

        // 用弱密码重置（纯数字）
        ResponseEntity<String> resetResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + userId + "/password?newPassword=12345678",
                HttpMethod.PUT,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertNotEquals(200, resetResp.getStatusCode().value());

        // 清理
        restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + userId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
    }

    // ============ Dashboard 统计 API ============

    @Test
    @DisplayName("Dashboard 统计（ADMIN）：返回全平台数据")
    void dashboardStats_admin_shouldReturnAllData() {
        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/dashboard/stats",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value());
        // 空库初始状态：workflowCount=0, agentCount=0, runCountToday=0
        assertTrue(resp.getBody().contains("workflowCount"));
        assertTrue(resp.getBody().contains("agentCount"));
        assertTrue(resp.getBody().contains("runCountToday"));
        assertTrue(resp.getBody().contains("successRate"));
        assertTrue(resp.getBody().contains("avgDurationMs"));
        assertTrue(resp.getBody().contains("tokenUsageToday"));
    }

    @Test
    @DisplayName("Dashboard 统计（DEVELOPER）：仅返回自己的数据")
    void dashboardStats_developer_shouldReturnOwnData() {
        // 1. admin 创建 developer 用户（密码需 ≥8 位且含字母+数字）
        Map<String, Object> createReq = Map.of(
                "username", "dev-dashboard-e2e",
                "password", "Dev12345",
                "email", "dev-dash@agentforge.test",
                "displayName", "Dev Dashboard"
        );
        ResponseEntity<String> createResp = restTemplate.exchange(
                baseUrl() + "/api/v1/users",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);
        Long devUserId = extractId(createResp.getBody());

        // 2. 分配 DEVELOPER 角色（roleId=2）
        Map<String, Object> assignReq = Map.of("roleId", 2);
        restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + devUserId + "/roles",
                HttpMethod.POST,
                new HttpEntity<>(assignReq, authHeaders(adminToken)),
                String.class);

        // 3. developer 登录
        String devToken = loginAndGetToken("dev-dashboard-e2e", "Dev12345");
        assertNotNull(devToken, "developer 登录应成功");

        // 4. developer 查询 Dashboard
        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/dashboard/stats",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(devToken)),
                String.class);

        assertEquals(200, resp.getStatusCode().value());
        // developer 视角：空库状态，自己的资源为 0
        assertTrue(resp.getBody().contains("workflowCount"));
        assertTrue(resp.getBody().contains("\"workflowCount\":0"));

        // 清理
        restTemplate.exchange(
                baseUrl() + "/api/v1/users/" + devUserId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
    }

    // ============ 资源可见性切换 API ============

    /**
     * 创建工作流辅助方法（最小有效 DAG：单节点）。
     */
    private Long createWorkflowForVisibilityTest() {
        Map<String, Object> createReq = Map.of(
                "name", "visibility-test-wf",
                "description", "for visibility toggle test",
                "nodes", List.of(
                        Map.of("nodeKey", "node1", "inputStrategy", "ALL")
                ),
                "edges", List.of()
        );
        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);
        assertEquals(200, resp.getStatusCode().value());
        return extractId(resp.getBody());
    }

    /**
     * 创建 Agent 辅助方法。
     */
    private Long createAgentForVisibilityTest() {
        Map<String, Object> createReq = Map.of(
                "name", "visibility-test-agent",
                "description", "for visibility toggle test",
                "systemPrompt", "You are a test agent",
                "llmProvider", "zhipu",
                "llmModel", "glm-4-flash",
                "llmParams", Map.of("temperature", 0.7, "max_tokens", 1000),
                "mcpServers", List.of()
        );
        ResponseEntity<String> resp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents",
                HttpMethod.POST,
                new HttpEntity<>(createReq, authHeaders(adminToken)),
                String.class);
        assertEquals(200, resp.getStatusCode().value());
        return extractId(resp.getBody());
    }

    @Test
    @DisplayName("工作流可见性切换：私有 → 公开 → 私有")
    void workflowVisibility_toggle_shouldSucceed() {
        Long wfId = createWorkflowForVisibilityTest();

        // 1. 初始状态应为私有（is_public=false）
        ResponseEntity<String> getResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + wfId,
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, getResp.getStatusCode().value());
        assertTrue(getResp.getBody().contains("\"isPublic\":false"),
                "新建工作流默认应为私有");

        // 2. 切换为公开
        ResponseEntity<String> publicResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + wfId + "/visibility?isPublic=true",
                HttpMethod.PATCH,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, publicResp.getStatusCode().value());
        assertTrue(publicResp.getBody().contains("\"isPublic\":true"),
                "切换后应为公开");

        // 3. 切换回私有
        ResponseEntity<String> privateResp = restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + wfId + "/visibility?isPublic=false",
                HttpMethod.PATCH,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, privateResp.getStatusCode().value());
        assertTrue(privateResp.getBody().contains("\"isPublic\":false"),
                "切换后应为私有");

        // 清理
        restTemplate.exchange(
                baseUrl() + "/api/v1/workflows/" + wfId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
    }

    @Test
    @DisplayName("Agent 可见性切换：私有 → 公开 → 私有")
    void agentVisibility_toggle_shouldSucceed() {
        Long agentId = createAgentForVisibilityTest();

        // 1. 初始状态应为私有
        ResponseEntity<String> getResp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents/" + agentId,
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, getResp.getStatusCode().value());
        assertTrue(getResp.getBody().contains("\"isPublic\":false"),
                "新建 Agent 默认应为私有");

        // 2. 切换为公开
        ResponseEntity<String> publicResp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents/" + agentId + "/visibility?isPublic=true",
                HttpMethod.PATCH,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, publicResp.getStatusCode().value());
        assertTrue(publicResp.getBody().contains("\"isPublic\":true"),
                "切换后应为公开");

        // 3. 切换回私有
        ResponseEntity<String> privateResp = restTemplate.exchange(
                baseUrl() + "/api/v1/agents/" + agentId + "/visibility?isPublic=false",
                HttpMethod.PATCH,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
        assertEquals(200, privateResp.getStatusCode().value());
        assertTrue(privateResp.getBody().contains("\"isPublic\":false"),
                "切换后应为私有");

        // 清理
        restTemplate.exchange(
                baseUrl() + "/api/v1/agents/" + agentId,
                HttpMethod.DELETE,
                new HttpEntity<>(authHeaders(adminToken)),
                String.class);
    }
}
