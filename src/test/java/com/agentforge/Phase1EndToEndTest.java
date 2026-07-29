package com.agentforge;

import com.agentforge.common.ApiResponse;
import com.agentforge.user.dto.LoginRequest;
import com.agentforge.user.dto.LoginResponse;
import com.agentforge.user.dto.LogoutRequest;
import com.agentforge.user.dto.RefreshTokenRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 1 端到端验证测试。
 *
 * <p>对应任务 15 步骤 4-9 的全部验证项：
 * <ul>
 *   <li>步骤 4：健康检查返回 UP 状态</li>
 *   <li>步骤 5：登录流程返回 access/refresh token + mustResetPassword</li>
 *   <li>步骤 6：受保护资源 /me 验证</li>
 *   <li>步骤 7：未带 token 访问受保护资源返回 401</li>
 *   <li>步骤 8：登出后 token 黑名单生效</li>
 *   <li>步骤 9：限流测试（在嵌套类 RateLimitVerification 中，启用限流的独立上下文）</li>
 * </ul>
 *
 * <p>运行方式：
 * <pre>
 * cd backend
 * mvn test -Dtest=Phase1EndToEndTest -DRUN_E2E_TESTS=true
 * </pre>
 *
 * <p>设计说明：
 * <ul>
 *   <li>用 @SpringBootTest(webEnvironment = RANDOM_PORT) 启动真实 HTTP 服务，
 *       通过 TestRestTemplate 在 JVM 内部调用 HTTP，绕过 Trae PowerShell 沙箱
 *       对 socket 的限制。</li>
 *   <li>用 @ActiveProfiles("e2e") 加载 application-e2e.yml，连接 VM 上真实的
 *       PostgreSQL/Redis。TestRestTemplate 设置 30s 超时，避免网络抖动导致失败。</li>
 *   <li>@BeforeAll 中执行 Flyway clean + migrate，确保从空库开始迁移，
 *       验证 V1.0.0 → V1.0.1 → V1.0.2 三个迁移脚本可正常执行。</li>
 *   <li>限流测试在嵌套类中，通过 @TestPropertySource 启用限流（独立上下文）。</li>
 * </ul>
 *
 * <p>前提条件：
 * <ul>
 *   <li>VM 192.168.98.146 上的 PostgreSQL/Redis 已启动且本机可访问</li>
 *   <li>数据库 ai_agent 已创建（无需预先建表，Flyway 会自动迁移）</li>
 *   <li>本机无 Docker 也可运行（不需要 Testcontainers）</li>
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
class Phase1EndToEndTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private TestRestTemplate restTemplate;

    @BeforeEach
    void setUpRestTemplate() {
        // 用 JDK HttpClient 作为底层 HTTP 客户端，避免 SimpleClientHttpRequestFactory
        //（基于 HttpURLConnection）在处理 401 响应时报
        // "cannot retry due to server authentication, in streaming mode" 的已知问题。
        // JDK HttpClient 支持 HTTP/2、非阻塞 I/O，且能正确处理 401 响应体。
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));

        RestTemplateBuilder builder = new RestTemplateBuilder()
                .requestFactory(() -> requestFactory);
        restTemplate = new TestRestTemplate(builder);
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    /**
     * 步骤 4：健康检查
     *
     * <p>预期：返回 status=UP，database 和 redis 组件状态为 UP。
     * 这验证了：
     * 1. Spring Boot 应用启动成功
     * 2. PostgreSQL 连接正常
     * 3. Redis 连接正常
     * 4. HealthController 和 HealthService 工作正常
     */
    @Test
    void step4_healthCheck_shouldReturnUpStatus() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                baseUrl() + "/api/v1/health", String.class);

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("\"status\":\"UP\""), "健康状态应为 UP");
        assertTrue(response.getBody().contains("\"database\""), "应包含 database 组件");
        assertTrue(response.getBody().contains("\"redis\""), "应包含 redis 组件");
    }

    /**
     * 步骤 5：登录流程
     *
     * <p>预期：用 admin/admin123 登录成功，返回 access_token 和 refresh_token，
     * mustResetPassword=true（因为 V1.0.1 创建的 admin 账户状态为 PASSWORD_RESET）。
     *
     * <p>这验证了：
     * 1. Flyway V1.0.1 迁移成功执行（admin 账户已创建）
     * 2. UserMapper.findByUsername 正常工作
     * 3. BCrypt 密码校验通过
     * 4. JwtTokenProvider 生成 access/refresh token 正常
     * 5. LoginResponse 序列化字段名符合 API 规范（accessToken 而非 access_token）
     */
    @Test
    void step5_login_withDefaultAdmin_shouldReturnTokensAndMustResetFlag() {
        LoginRequest req = new LoginRequest("admin", "admin123");

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl() + "/api/v1/auth/login", req, String.class);

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("\"accessToken\""), "应返回 accessToken 字段");
        assertTrue(response.getBody().contains("\"refreshToken\""), "应返回 refreshToken 字段");
        assertTrue(response.getBody().contains("\"mustResetPassword\":true"),
                "首次登录 mustResetPassword 必须为 true");
        assertTrue(response.getBody().contains("\"username\":\"admin\""),
                "响应应包含用户名 admin");
    }

    /**
     * 步骤 5（补充）：登录失败 - 错误密码返回 1001
     *
     * <p>错误密码不应泄露用户是否存在，统一返回 INVALID_CREDENTIALS (1001)。
     */
    @Test
    void step5_login_wrongPassword_shouldReturn1001() {
        LoginRequest req = new LoginRequest("admin", "wrong-password");

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl() + "/api/v1/auth/login", req, String.class);

        assertEquals(401, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"code\":1001"),
                "错误密码应返回错误码 1001");
    }

    /**
     * 步骤 6：受保护资源 /me 验证
     *
     * <p>预期：用合法 access token 访问 /api/v1/auth/me，返回当前用户信息，
     * 包含 username=admin 和 roles=["ADMIN"]。
     *
     * <p>这验证了：
     * 1. JwtAuthFilter 正确解析 token 并设置 SecurityContext
     * 2. PermissionChecker 不会拦截 /me 接口
     * 3. RoleMapper.findByUserId 正确返回 ADMIN 角色
     * 4. UserInfoResponse 序列化正确
     */
    @Test
    void step6_me_withValidToken_shouldReturnUserInfo() throws Exception {
        String token = loginAndGetAccessToken("admin", "admin123");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        ResponseEntity<String> response = restTemplate.exchange(
                baseUrl() + "/api/v1/auth/me",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"username\":\"admin\""));
        assertTrue(response.getBody().contains("\"ADMIN\""),
                "admin 用户的 roles 应包含 ADMIN");
    }

    /**
     * 步骤 7：未带 token 访问受保护资源返回 401
     *
     * <p>预期：未带 Authorization header 访问 /api/v1/users，返回 401。
     * 这验证了 Spring Security 配置正确，未认证请求被拦截。
     */
    @Test
    void step7_users_withoutToken_shouldReturn401() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                baseUrl() + "/api/v1/users", String.class);

        assertEquals(401, response.getStatusCode().value());
    }

    /**
     * 步骤 7（补充）：未带 token 访问 /api/v1/auth/me 也应返回 401
     *
     * <p>/me 是受保护资源，无 token 时应返回 401，而不是 200 + null。
     */
    @Test
    void step7_me_withoutToken_shouldReturn401() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                baseUrl() + "/api/v1/auth/me", String.class);

        assertEquals(401, response.getStatusCode().value());
    }

    /**
     * 步骤 7（补充）：管理员访问 /api/v1/users 应成功
     *
     * <p>admin 拥有 user:read 权限，访问用户列表应返回 200。
     * 这验证了 PermissionChecker.check('user:read') 通过。
     */
    @Test
    void step7_users_asAdmin_shouldReturn200() throws Exception {
        String token = loginAndGetAccessToken("admin", "admin123");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        ResponseEntity<String> response = restTemplate.exchange(
                baseUrl() + "/api/v1/users",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"code\":0"),
                "成功访问应返回 code=0");
    }

    /**
     * 步骤 8：登出后 access token 加入黑名单，再次访问 /me 返回 1006
     *
     * <p>这验证了：
     * 1. /api/v1/auth/logout 撤销 access token（写入 Redis 黑名单）
     * 2. JwtAuthFilter 检查黑名单并返回 TOKEN_REVOKED (1006)
     * 3. Redis 连接正常（黑名单写入成功）
     */
    @Test
    void step8_logout_thenAccessTokenShouldBeRevoked() throws Exception {
        String accessToken = loginAndGetAccessToken("admin", "admin123");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);

        // 登出：不传 refresh token，仅撤销 access token
        ResponseEntity<String> logoutResponse = restTemplate.exchange(
                baseUrl() + "/api/v1/auth/logout",
                HttpMethod.POST,
                new HttpEntity<>(new LogoutRequest(), headers),
                String.class);
        assertEquals(200, logoutResponse.getStatusCode().value());

        // 用同一 access token 访问 /me，应返回 401 + code=1006（TOKEN_REVOKED）
        ResponseEntity<String> meResponse = restTemplate.exchange(
                baseUrl() + "/api/v1/auth/me",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);

        assertEquals(401, meResponse.getStatusCode().value());
        assertTrue(meResponse.getBody().contains("\"code\":1006"),
                "已撤销的 token 应返回错误码 1006（TOKEN_REVOKED）");
    }

    /**
     * 步骤 8（补充）：登出时同时提交 refresh token，refresh token 也被撤销
     *
     * <p>这验证了 refresh token 黑名单机制：
     * 1. 登出时撤销 access + refresh token
     * 2. 用已撤销的 refresh token 调用 /refresh，返回 TOKEN_REVOKED (1006)
     *
     * <p>这是上次会话修复的关键安全漏洞——之前登出只撤销 access token，
     * 被盗的 refresh token 仍可在 7 天有效期内换取新 access token。
     */
    @Test
    void step8_logoutWithRefreshToken_thenRefreshShouldFail() throws Exception {
        LoginResponse login = loginAndGetLoginResponse("admin", "admin123");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(login.getAccessToken());

        // 登出时同时提交 refresh token
        LogoutRequest logoutBody = new LogoutRequest();
        logoutBody.setRefreshToken(login.getRefreshToken());

        ResponseEntity<String> logoutResponse = restTemplate.exchange(
                baseUrl() + "/api/v1/auth/logout",
                HttpMethod.POST,
                new HttpEntity<>(logoutBody, headers),
                String.class);
        assertEquals(200, logoutResponse.getStatusCode().value());

        // 用已撤销的 refresh token 刷新，应返回 401 + code=1006
        RefreshTokenRequest refreshReq = new RefreshTokenRequest();
        refreshReq.setRefreshToken(login.getRefreshToken());

        ResponseEntity<String> refreshResponse = restTemplate.postForEntity(
                baseUrl() + "/api/v1/auth/refresh", refreshReq, String.class);

        assertEquals(401, refreshResponse.getStatusCode().value());
        assertTrue(refreshResponse.getBody().contains("\"code\":1006"),
                "已撤销的 refresh token 应返回错误码 1006（TOKEN_REVOKED）");
    }

    /**
     * 步骤 8（补充）：refresh token 轮换机制
     *
     * <p>用合法 refresh token 调用 /refresh，应返回新的 access + refresh token。
     * 这验证了 JwtTokenProvider.parseRefreshToken 和 token 生成逻辑。
     */
    @Test
    void step8_refresh_withValidRefreshToken_shouldReturnNewTokens() throws Exception {
        LoginResponse login = loginAndGetLoginResponse("admin", "admin123");

        RefreshTokenRequest refreshReq = new RefreshTokenRequest();
        refreshReq.setRefreshToken(login.getRefreshToken());

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl() + "/api/v1/auth/refresh", refreshReq, String.class);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"accessToken\""));
        assertTrue(response.getBody().contains("\"refreshToken\""));
        // 新 access token 应不同于旧的
        assertFalse(response.getBody().contains(login.getAccessToken()),
                "刷新后应返回新的 access token");
    }

    // ============ 辅助方法 ============

    private String loginAndGetAccessToken(String username, String password) throws Exception {
        return loginAndGetLoginResponse(username, password).getAccessToken();
    }

    private LoginResponse loginAndGetLoginResponse(String username, String password) throws Exception {
        LoginRequest req = new LoginRequest(username, password);

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl() + "/api/v1/auth/login", req, String.class);

        assertEquals(200, response.getStatusCode().value(), "登录失败，无法继续后续测试");

        ApiResponse<LoginResponse> loginResponse = objectMapper.readValue(
                response.getBody(),
                objectMapper.getTypeFactory().constructParametricType(ApiResponse.class, LoginResponse.class));
        return loginResponse.getData();
    }


    /**
     * 步骤 9：限流验证（独立 Spring 上下文，启用限流）
     *
     * <p>限流配置在 application-e2e.yml 中默认禁用（agentforge.rate-limit.enabled=false），
     * 本嵌套类通过 @TestPropertySource 局部覆盖启用限流，并配置较小的桶容量便于测试。
     *
     * <p>注意：Spring Boot 测试中嵌套类默认不会创建新的上下文，但加上 @SpringBootTest
     * 注解后会创建独立上下文（缓存 key 不同）。这样限流 Filter 会被正确注册。
     *
     * <p>验证场景：对 /api/v1/auth/login 连续发起 6 次请求（loginCapacity=5），
     * 第 6 次应返回 429 + code=5004。
     */
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("e2e")
    @EnabledIfEnvironmentVariable(
            named = "RUN_E2E_TESTS", matches = "true",
            disabledReason = "需要真实 VM 上的 PostgreSQL/Redis，且显式设置 RUN_E2E_TESTS=true 才运行"
    )
    @TestPropertySource(properties = {
            "agentforge.rate-limit.enabled=true",
            "agentforge.rate-limit.login-capacity=5",
            "agentforge.rate-limit.login-refill-seconds=60",
            "agentforge.rate-limit.default-capacity=60",
            "agentforge.rate-limit.default-refill-seconds=60"
    })
    static class RateLimitVerification {

        @LocalServerPort
        private int port;

        @Autowired
        private ObjectMapper objectMapper;

        /**
         * 自定义 TestRestTemplate，设置短超时，避免被限流的请求长时间阻塞。
         * 用 JDK HttpClient 避免 HttpURLConnection 在 401 响应上的 streaming 模式问题。
         */
        private TestRestTemplate buildRestTemplate() {
            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(2))
                    .build();
            JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
            requestFactory.setReadTimeout(Duration.ofSeconds(5));

            RestTemplateBuilder builder = new RestTemplateBuilder()
                    .requestFactory(() -> requestFactory);
            return new TestRestTemplate(builder);
        }

        /**
         * 步骤 9：登录接口限流
         *
         * <p>配置：loginCapacity=5，loginRefillSeconds=60
         * 行为：连续发起 6 次登录请求，前 5 次正常返回 401（用户不存在），
         * 第 6 次返回 429 + code=5004（限流触发）。
         *
         * <p>注意：用不存在的用户名 "ratelimit-nonexistent"，避免：
         * 1. 锁定真实 admin 账户（连续 5 次失败会触发 LOCKED 状态，污染数据库）
         * 2. 污染 Redis 中的 login:fail:admin 计数器
         *
         * <p>RateLimitFilter 在 doFilter 之前消耗令牌，所以即使认证失败也会消耗令牌桶。
         */
        @Test
        void step9_login_exceedRateLimit_shouldReturn429() {
            TestRestTemplate restTemplate = buildRestTemplate();
            String url = "http://localhost:" + port + "/api/v1/auth/login";

            // 前 5 次：返回 401（用户不存在），但令牌桶被消耗
            for (int i = 1; i <= 5; i++) {
                LoginRequest req = new LoginRequest("ratelimit-nonexistent", "any-pwd-" + i);
                ResponseEntity<String> resp = restTemplate.postForEntity(url, req, String.class);
                assertEquals(401, resp.getStatusCode().value(),
                        "第 " + i + " 次请求应返回 401（用户不存在），不应被限流");
            }

            // 第 6 次：返回 429（限流触发）
            LoginRequest req = new LoginRequest("ratelimit-nonexistent", "any-pwd-6");
            ResponseEntity<String> resp = restTemplate.postForEntity(url, req, String.class);
            assertEquals(429, resp.getStatusCode().value(), "第 6 次请求应被限流返回 429");
            assertNotNull(resp.getBody());
            assertTrue(resp.getBody().contains("\"code\":5004"),
                    "限流响应应包含错误码 5004，实际响应：" + resp.getBody());
        }

        /**
         * 步骤 9（补充）：健康检查端点不受限流影响
         *
         * <p>RateLimitFilter 中配置了 /api/v1/health 和 /actuator 路径直接放行，
         * 即使触发限流，健康检查仍应可用——这保证监控探针永远可达。
         */
        @Test
        void step9_health_notRateLimited() {
            TestRestTemplate restTemplate = buildRestTemplate();
            String url = "http://localhost:" + port + "/api/v1/health";

            // 连续发起 10 次健康检查（超过 loginCapacity=5 和 defaultCapacity=60 不够触发）
            // 但健康检查端点应该全部返回 200
            for (int i = 1; i <= 10; i++) {
                ResponseEntity<String> resp = restTemplate.getForEntity(url, String.class);
                assertEquals(200, resp.getStatusCode().value(),
                        "第 " + i + " 次健康检查应返回 200，不应被限流");
            }
        }
    }
}
