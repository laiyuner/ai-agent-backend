package com.agentforge;

import com.agentforge.agent.entity.Agent;
import com.agentforge.agent.entity.AgentMcp;
import com.agentforge.agent.mapper.AgentMapper;
import com.agentforge.agent.mapper.AgentMcpMapper;
import com.agentforge.common.ApiResponse;
import com.agentforge.common.CryptoUtil;
import com.agentforge.common.ErrorCode;
import com.agentforge.llm.entity.LlmProviderConfig;
import com.agentforge.llm.mapper.LlmProviderConfigMapper;
import com.agentforge.mcp.entity.McpServer;
import com.agentforge.mcp.mapper.McpServerMapper;
import com.agentforge.run.entity.NodeRun;
import com.agentforge.run.entity.WorkflowRun;
import com.agentforge.run.mapper.NodeRunMapper;
import com.agentforge.run.mapper.WorkflowRunMapper;
import com.agentforge.workflow.entity.Workflow;
import com.agentforge.workflow.entity.WorkflowEdge;
import com.agentforge.workflow.entity.WorkflowNode;
import com.agentforge.workflow.mapper.WorkflowEdgeMapper;
import com.agentforge.workflow.mapper.WorkflowMapper;
import com.agentforge.workflow.mapper.WorkflowNodeMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 3b 端到端测试（gRPC 模式）。
 *
 * <p><b>注意：</b>本测试需要 Python Agent 服务运行中（默认 127.0.0.1:50051），
 * 并配置 {@code agentforge.node-runner.type=grpc}。
 * 沙箱环境无法连接 Python 服务时，本测试会跳过。
 *
 * <p>测试场景：
 * <ol>
 *   <li>配置 LLM Provider（智谱 GLM-4-Flash）</li>
 *   <li>创建 Agent（react 模式，使用真实 LLM）</li>
 *   <li>创建工作流（单节点，PUBLISHED）</li>
 *   <li>触发执行</li>
 *   <li>等待执行完成，验证 SUCCESS</li>
 * </ol>
 *
 * <p>运行方式：
 * <pre>{@code
 * # 1. 启动 Python Agent
 * cd python-runtime
 * python -m venv .venv
 * .venv\Scripts\activate
 * pip install -r requirements.txt
 * python generate_proto.py
 * # 配置 .env 中的 ZHIPU_API_KEY
 * python -m agentforge_runtime.server
 *
 * # 2. 配置 Java 后端为 grpc 模式
 * # 设置环境变量 AGENTFORGE_NODE_RUNNER_TYPE=grpc
 * # 或在 application-dev.yml 中设置 agentforge.node-runner.type: grpc
 *
 * # 3. 运行测试
 * mvn test -Dtest=Phase3bEndToEndTest
 * }</pre>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase3bEndToEndTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private WorkflowMapper workflowMapper;

    @Autowired
    private WorkflowNodeMapper workflowNodeMapper;

    @Autowired
    private WorkflowEdgeMapper workflowEdgeMapper;

    @Autowired
    private AgentMapper agentMapper;

    @Autowired
    private LlmProviderConfigMapper llmProviderConfigMapper;

    @Autowired
    private CryptoUtil cryptoUtil;

    @Autowired
    private WorkflowRunMapper workflowRunMapper;

    @Autowired
    private NodeRunMapper nodeRunMapper;

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${agentforge.node-runner.type:mock}")
    private String nodeRunnerType;

    @Value("${agentforge.grpc.host:127.0.0.1}")
    private String grpcHost;

    @Value("${agentforge.grpc.port:50051}")
    private int grpcPort;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String authToken;

    @BeforeEach
    void setUp() {
        // 配置 TestRestTemplate 使用 JdkClientHttpRequestFactory
        // 避免 SimpleClientHttpRequestFactory 在 401 响应上的 bug
        restTemplate.getRestTemplate().setRequestFactory(
                new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(10))
                        .build())
        );

        // 登录获取 token（假设 Phase 1 测试已创建 admin 用户）
        try {
            Map<String, String> loginRequest = new HashMap<>();
            loginRequest.put("username", "admin");
            loginRequest.put("password", "admin123");

            ResponseEntity<ApiResponse<Map<String, Object>>> response = restTemplate.exchange(
                    URI.create("http://localhost:" + port + "/api/v1/auth/login"),
                    HttpMethod.POST,
                    new HttpEntity<>(loginRequest, jsonHeaders()),
                    new ParameterizedTypeReference<>() {}
            );

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null
                    && response.getBody().getData() != null) {
                authToken = (String) response.getBody().getData().get("accessToken");
            }
        } catch (Exception e) {
            // 登录失败时跳过测试
            authToken = null;
        }
    }

    @Test
    @DisplayName("Phase 3b gRPC 端到端：智谱 GLM-4-Flash 单节点执行")
    void phase3b_grpcEndToEnd_singleNodeExecution() throws Exception {
        // 如果 Python Agent 服务未运行，跳过测试
        if (!isGrpcModeEnabled() || !isPythonAgentRunning()) {
            System.out.println("跳过测试：Python Agent 服务未运行或非 grpc 模式");
            return;
        }

        // 1. 配置 LLM Provider
        // 先打印所有已配置的 provider，便于诊断
        List<LlmProviderConfig> allProviders = llmProviderConfigMapper.findAll();
        System.out.println("==== 数据库中所有 LLM Provider 配置 ====");
        for (LlmProviderConfig p : allProviders) {
            System.out.println("  provider=" + p.getProvider()
                    + ", enabled=" + p.getEnabled()
                    + ", baseUrl=" + p.getBaseUrl()
                    + ", hasApiKey=" + (p.getApiKeyEncrypted() != null && p.getApiKeyEncrypted().length > 0));
        }
        System.out.println("========================================");

        LlmProviderConfig providerConfig = llmProviderConfigMapper.findByProvider("zhipu");
        if (providerConfig == null) {
            System.out.println("跳过测试：未配置 zhipu LLM Provider（请检查 provider 字段大小写）");
            return;
        }

        // 2. 创建 Agent
        Agent agent = new Agent();
        agent.setName("phase3b-test-agent");
        agent.setDescription("Phase 3b 端到端测试 Agent");
        agent.setSystemPrompt("你是一个有用的助手，请简洁回答用户的问题。");
        agent.setLlmProvider("zhipu");
        agent.setLlmModel("glm-4-flash");
        agent.setLlmParams(new HashMap<>());
        agent.setRetryCount(1);
        agent.setRetryBackoffMs(1000L); // 必须显式设置，DB 该列 NOT NULL DEFAULT 但 MyBatis 会传 null
        agent.setTimeoutMs(60000);
        agent.setOwnerId(1L);
        agent.setIsPublic(false);
        agentMapper.insert(agent);

        // 3. 创建工作流
        Workflow workflow = new Workflow();
        workflow.setName("phase3b-test-workflow");
        workflow.setDescription("Phase 3b 端到端测试工作流");
        workflow.setStatus("DRAFT");
        workflow.setVersion(1);
        workflow.setOwnerId(1L);
        workflow.setIsPublic(false); // 必须显式设置，DB 该列 NOT NULL DEFAULT 但 MyBatis 会传 null
        workflowMapper.insert(workflow);

        // 4. 创建节点（用 batchInsert）
        WorkflowNode node = new WorkflowNode();
        node.setNodeKey("assistant");
        node.setAgentId(agent.getId());
        node.setInputStrategy("ALL");
        node.setPositionX(0);
        node.setPositionY(0);
        workflowNodeMapper.batchInsert(workflow.getId(), List.of(node));

        // 5. 发布工作流
        workflowMapper.updateStatus(workflow.getId(), "PUBLISHED", workflow.getVersion() + 1);

        // 6. 触发执行
        Map<String, Object> runRequest = new HashMap<>();
        runRequest.put("input", "你好，请用一句话介绍你自己。");

        ResponseEntity<ApiResponse<Map<String, Object>>> response = restTemplate.exchange(
                URI.create("http://localhost:" + port + "/api/v1/workflows/" + workflow.getId() + "/runs"),
                HttpMethod.POST,
                new HttpEntity<>(runRequest, authHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        // RunController 返回 RunResponse 对象，字段名是 id（不是 runId）
        Long runId = ((Number) response.getBody().getData().get("id")).longValue();
        assertNotNull(runId);

        // 7. 轮询等待执行完成
        WorkflowRun run = waitForRunCompletion(runId, 60);
        assertNotNull(run);
        // 失败时打印错误信息，便于诊断
        if (!"SUCCESS".equals(run.getStatus())) {
            System.out.println("==== 工作流执行失败诊断 ====");
            System.out.println("  runId=" + run.getId());
            System.out.println("  status=" + run.getStatus());
            System.out.println("  errorMsg=" + run.getErrorMsg());
            System.out.println("  output=" + run.getOutput());
            // 查询节点执行记录，看哪个节点失败
            List<NodeRun> failedNodeRuns = nodeRunMapper.findByWorkflowRunId(runId);
            for (NodeRun nr : failedNodeRuns) {
                System.out.println("  nodeRun: nodeKey=" + nr.getNodeKey()
                        + ", status=" + nr.getStatus()
                        + ", errorMsg=" + nr.getErrorMsg()
                        + ", output=" + nr.getOutput());
            }
            System.out.println("============================");
        }
        assertEquals("SUCCESS", run.getStatus());
        assertNotNull(run.getOutput());
        assertFalse(run.getOutput().isEmpty());

        // 8. 验证节点执行记录
        List<NodeRun> nodeRuns = nodeRunMapper.findByWorkflowRunId(runId);
        assertFalse(nodeRuns.isEmpty());
        NodeRun nodeRun = nodeRuns.get(0);
        assertEquals("SUCCESS", nodeRun.getStatus());
        assertNotNull(nodeRun.getOutput());

        // 清理：按外键依赖顺序删除（子表先于父表）
        // workflow_run 引用 workflow，node_run 引用 workflow_run，
        // workflow_edge/workflow_node 引用 workflow，agent_mcp 引用 agent
        try {
            jdbcTemplate.update("DELETE FROM node_run WHERE workflow_run_id IN (SELECT id FROM workflow_run WHERE workflow_id = ?)", workflow.getId());
            jdbcTemplate.update("DELETE FROM workflow_run WHERE workflow_id = ?", workflow.getId());
            workflowEdgeMapper.deleteByWorkflowId(workflow.getId());
            workflowNodeMapper.deleteByWorkflowId(workflow.getId());
            workflowMapper.delete(workflow.getId());
            jdbcTemplate.update("DELETE FROM agent_mcp WHERE agent_id = ?", agent.getId());
            agentMapper.delete(agent.getId());
        } catch (Exception e) {
            System.out.println("清理测试数据失败（不影响测试结论）：" + e.getMessage());
        }
    }

    // ============ 辅助方法 ============

    private boolean isGrpcModeEnabled() {
        // 优先读 Spring 配置 agentforge.node-runner.type，其次读环境变量
        if ("grpc".equalsIgnoreCase(nodeRunnerType)) {
            return true;
        }
        String envType = System.getenv("AGENTFORGE_NODE_RUNNER_TYPE");
        return "grpc".equalsIgnoreCase(envType);
    }

    private boolean isPythonAgentRunning() {
        // 尝试 TCP 连接 Python Agent gRPC 端口，3 秒超时
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(grpcHost, grpcPort), 3000);
            return socket.isConnected();
        } catch (Exception e) {
            System.out.println("Python Agent 服务检测失败（" + grpcHost + ":" + grpcPort + "）：" + e.getMessage());
            return false;
        }
    }

    private WorkflowRun waitForRunCompletion(Long runId, long timeoutSeconds) throws InterruptedException {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutSeconds * 1000) {
            WorkflowRun run = workflowRunMapper.findById(runId);
            if (run != null && ("SUCCESS".equals(run.getStatus())
                    || "FAILED".equals(run.getStatus())
                    || "TERMINATED".equals(run.getStatus()))) {
                return run;
            }
            Thread.sleep(1000);
        }
        return null;
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private HttpHeaders authHeaders() {
        HttpHeaders headers = jsonHeaders();
        if (authToken != null) {
            headers.setBearerAuth(authToken);
        }
        return headers;
    }
}
