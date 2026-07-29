package com.agentforge.user.controller;

import com.agentforge.TestcontainersBase;
import com.agentforge.common.ApiResponse;
import com.agentforge.user.dto.LoginRequest;
import com.agentforge.user.dto.LoginResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 认证 API 集成测试，使用 Testcontainers 提供隔离的 PostgreSQL + Redis 容器。
 *
 * <p>运行前提：本机已安装 Docker。
 *
 * <p>运行方式：
 * <pre>
 * cd backend
 * # 默认跳过（无环境变量时）。设置 RUN_INTEGRATION_TESTS=true 启用
 * mvn test -Dtest=AuthControllerIntegrationTest -DRUN_INTEGRATION_TESTS=true
 * </pre>
 *
 * <p>测试覆盖：
 * <ul>
 *   <li>登录成功（默认 admin 账户）</li>
 *   <li>登录失败：错误密码、不存在用户</li>
 *   <li>未认证访问受保护资源 → 401</li>
 *   <li>token 认证访问 /me → 200</li>
 *   <li>健康检查端点</li>
 *   <li>登出后 token 失效（Redis 黑名单）</li>
 *   <li>管理员访问用户列表</li>
 * </ul>
 *
 * <p>注意：测试使用 Flyway 自动迁移，依赖 V1.0.0 和 V1.0.1 迁移脚本初始化的 admin 账户。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        // 集成测试用固定 JWT secret，避免依赖环境变量
        "agentforge.jwt.secret=integration-test-secret-key-must-be-at-least-256-bits-long-for-hs256",
        // 集成测试禁用限流，避免连续请求被拦截
        "agentforge.rate-limit.enabled=false"
})
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
        named = "RUN_INTEGRATION_TESTS", matches = "true",
        disabledReason = "需要 Docker 环境且显式设置 RUN_INTEGRATION_TESTS=true 才运行"
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AuthControllerIntegrationTest extends TestcontainersBase {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void login_withDefaultAdmin_shouldReturnTokens() throws Exception {
        LoginRequest req = new LoginRequest();
        req.setUsername("admin");
        req.setPassword("admin123");

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.data.userInfo.username").value("admin"))
                .andExpect(jsonPath("$.data.mustResetPassword").value(true));
    }

    @Test
    void login_wrongPassword_shouldReturn1001() throws Exception {
        LoginRequest req = new LoginRequest();
        req.setUsername("admin");
        req.setPassword("wrong");

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1001));
    }

    @Test
    void login_userNotExists_shouldReturn1001() throws Exception {
        LoginRequest req = new LoginRequest();
        req.setUsername("ghost");
        req.setPassword("any");

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1001));
    }

    @Test
    void me_withoutToken_shouldReturn401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void me_withValidToken_shouldReturnUserInfo() throws Exception {
        String token = loginAndGetToken("admin", "admin123");

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("admin"))
                .andExpect(jsonPath("$.data.roles[0]").value("ADMIN"));
    }

    @Test
    void health_shouldReturnUpStatus() throws Exception {
        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.components.database.status").value("UP"))
                .andExpect(jsonPath("$.data.components.redis.status").value("UP"));
    }

    @Test
    void logout_thenMeShouldReturn401() throws Exception {
        String token = loginAndGetToken("admin", "admin123");

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(1006));
    }

    @Test
    void accessProtectedResource_asAdmin_shouldSucceed() throws Exception {
        String token = loginAndGetToken("admin", "admin123");

        mockMvc.perform(get("/api/v1/users")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    /**
     * 辅助方法：登录并返回 access token。
     * 抽取公共登录逻辑，避免每个测试重复编写。
     */
    private String loginAndGetToken(String username, String password) throws Exception {
        LoginRequest req = new LoginRequest();
        req.setUsername(username);
        req.setPassword(password);

        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andReturn();

        ApiResponse<LoginResponse> response = objectMapper.readValue(
                result.getResponse().getContentAsString(),
                objectMapper.getTypeFactory().constructParametricType(ApiResponse.class, LoginResponse.class));
        return response.getData().getAccessToken();
    }
}
