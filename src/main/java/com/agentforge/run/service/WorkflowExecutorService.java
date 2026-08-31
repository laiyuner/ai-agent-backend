package com.agentforge.run.service;

import com.agentforge.agent.entity.Agent;
import com.agentforge.agent.entity.AgentMcp;
import com.agentforge.agent.mapper.AgentMapper;
import com.agentforge.agent.mapper.AgentMcpMapper;
import com.agentforge.common.BusinessException;
import com.agentforge.run.grpc.GrpcNodeRunner;
import com.agentforge.common.CryptoUtil;
import com.agentforge.common.ErrorCode;
import com.agentforge.llm.entity.LlmProviderConfig;
import com.agentforge.llm.mapper.LlmProviderConfigMapper;
import com.agentforge.mcp.entity.McpServer;
import com.agentforge.mcp.mapper.McpServerMapper;
import com.agentforge.run.engine.ContextManager;
import com.agentforge.run.engine.DagParser;
import com.agentforge.run.engine.NodeEventCallback;
import com.agentforge.run.engine.NodeExecutionRequest;
import com.agentforge.run.engine.NodeResult;
import com.agentforge.run.engine.NodeRunner;
import com.agentforge.run.engine.ParsedDag;
import com.agentforge.run.engine.Scheduler;
import com.agentforge.run.engine.WorkflowExecutionResult;
import com.agentforge.run.entity.NodeRun;
import com.agentforge.run.entity.WorkflowRun;
import com.agentforge.run.mapper.NodeRunMapper;
import com.agentforge.run.mapper.WorkflowRunMapper;
import com.agentforge.security.PermissionChecker;
import com.agentforge.workflow.entity.Workflow;
import com.agentforge.workflow.entity.WorkflowEdge;
import com.agentforge.workflow.entity.WorkflowNode;
import com.agentforge.workflow.mapper.WorkflowEdgeMapper;
import com.agentforge.workflow.mapper.WorkflowMapper;
import com.agentforge.workflow.mapper.WorkflowNodeMapper;
import com.agentforge.ws.dto.WebSocketEventType;
import com.agentforge.ws.redis.WebSocketEventPublisher;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工作流执行编排服务，负责工作流的触发、异步执行和终止。
 *
 * <p>核心职责：
 * <ul>
 *   <li>{@link #startRun}：触发工作流执行，创建执行记录并异步启动调度</li>
 *   <li>{@link #executeRun}：异步执行工作流，编排 快照加载 -> DAG 解析 -> 节点记录创建 -> 调度执行 -> 结果持久化</li>
 *   <li>{@link #terminateRun}：终止正在执行的工作流</li>
 * </ul>
 *
 * <p>执行流程：
 * <ol>
 *   <li>startRun 校验工作流状态（PUBLISHED），构建快照，创建 WorkflowRun（PENDING）</li>
 *   <li>startRun 通过 Spring 代理调用 executeRun（@Async），确保异步执行生效</li>
 *   <li>executeRun 更新状态为 RUNNING，从快照加载节点和边，解析 DAG</li>
 *   <li>executeRun 为每个节点创建 NodeRun（PENDING），构建事件回调</li>
 *   <li>executeRun 调用 {@link Scheduler#schedule} 执行工作流</li>
 *   <li>executeRun 根据执行结果更新 WorkflowRun 终态和各 NodeRun 终态</li>
 * </ol>
 *
 * <p>异步调用说明：Spring 的 @Async 基于 AOP 代理，同类内直接调用不会生效。
 * 因此通过 {@code @Lazy} 自注入（self 字段），经由代理对象调用 executeRun。
 */
@Slf4j
@Service
public class WorkflowExecutorService {

    private final WorkflowMapper workflowMapper;
    private final WorkflowNodeMapper workflowNodeMapper;
    private final WorkflowEdgeMapper workflowEdgeMapper;
    private final AgentMapper agentMapper;
    private final AgentMcpMapper agentMcpMapper;
    private final LlmProviderConfigMapper llmProviderConfigMapper;
    private final McpServerMapper mcpServerMapper;
    private final CryptoUtil cryptoUtil;
    private final WorkflowRunMapper workflowRunMapper;
    private final NodeRunMapper nodeRunMapper;
    private final Scheduler scheduler;
    private final ContextManager contextManager;
    private final NodeRunner nodeRunner;
    private final PermissionChecker permissionChecker;
    private final ObjectMapper objectMapper;
    /**
     * WebSocket 事件发布器，用于实时推送工作流执行事件到前端。
     * 事件发布采用 fire-and-forget 模式，失败不影响主流程。
     */
    private final WebSocketEventPublisher eventPublisher;

    /**
     * 自注入引用，用于通过 Spring 代理调用 @Async 方法。
     *
     * <p>Spring 的 @Async 注解基于 AOP 代理实现，同类方法直接调用（this.executeRun()）
     * 会绕过代理，导致异步不生效。通过 @Lazy 自注入确保调用经过代理。
     */
    private final WorkflowExecutorService self;

    /**
     * 构造器注入所有依赖。
     *
     * @param workflowMapper      工作流 Mapper
     * @param workflowNodeMapper  节点 Mapper
     * @param workflowEdgeMapper  边 Mapper
     * @param agentMapper         Agent Mapper
     * @param agentMcpMapper      Agent-MCP 关联 Mapper
     * @param llmProviderConfigMapper LLM 供应商配置 Mapper
     * @param mcpServerMapper     MCP 服务器 Mapper
     * @param cryptoUtil          AES 加解密工具
     * @param workflowRunMapper   执行记录 Mapper
     * @param nodeRunMapper       节点执行记录 Mapper
     * @param scheduler           分层并发调度器
     * @param contextManager      上下文管理器
     * @param nodeRunner          节点执行器（MockNodeRunner）
     * @param permissionChecker   权限校验器
     * @param objectMapper        Jackson JSON 序列化器
     * @param eventPublisher      WebSocket 事件发布器
     * @param self                自注入引用（@Lazy 避免循环依赖）
     */
    public WorkflowExecutorService(WorkflowMapper workflowMapper,
                                   WorkflowNodeMapper workflowNodeMapper,
                                   WorkflowEdgeMapper workflowEdgeMapper,
                                   AgentMapper agentMapper,
                                   AgentMcpMapper agentMcpMapper,
                                   LlmProviderConfigMapper llmProviderConfigMapper,
                                   McpServerMapper mcpServerMapper,
                                   CryptoUtil cryptoUtil,
                                   WorkflowRunMapper workflowRunMapper,
                                   NodeRunMapper nodeRunMapper,
                                   Scheduler scheduler,
                                   ContextManager contextManager,
                                   NodeRunner nodeRunner,
                                   PermissionChecker permissionChecker,
                                   ObjectMapper objectMapper,
                                   WebSocketEventPublisher eventPublisher,
                                   @Lazy WorkflowExecutorService self) {
        this.workflowMapper = workflowMapper;
        this.workflowNodeMapper = workflowNodeMapper;
        this.workflowEdgeMapper = workflowEdgeMapper;
        this.agentMapper = agentMapper;
        this.agentMcpMapper = agentMcpMapper;
        this.llmProviderConfigMapper = llmProviderConfigMapper;
        this.mcpServerMapper = mcpServerMapper;
        this.cryptoUtil = cryptoUtil;
        this.workflowRunMapper = workflowRunMapper;
        this.nodeRunMapper = nodeRunMapper;
        this.scheduler = scheduler;
        this.contextManager = contextManager;
        this.nodeRunner = nodeRunner;
        this.permissionChecker = permissionChecker;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.self = self;
    }

    /**
     * 触发工作流执行（同步返回 runId，异步执行）。
     *
     * <p>执行流程：
     * <ol>
     *   <li>加载 Workflow，不存在抛 {@link ErrorCode#WORKFLOW_NOT_FOUND}</li>
     *   <li>校验 workflow.status == "PUBLISHED"，否则抛 {@link ErrorCode#WORKFLOW_NOT_PUBLISHED}</li>
     *   <li>加载节点和边，构建工作流快照</li>
     *   <li>创建 WorkflowRun 记录（status=PENDING）</li>
     *   <li>通过代理调用 executeRun（@Async），异步执行工作流</li>
     *   <li>返回 runId</li>
     * </ol>
     *
     * @param workflowId 工作流 ID
     * @param input      工作流输入文本
     * @param userId     触发执行的用户 ID
     * @return 工作流执行记录 ID
     * @throws BusinessException 当工作流不存在或未发布时抛出对应错误码
     */
    @Transactional
    public Long startRun(Long workflowId, String input, Long userId) {
        // 1. 加载工作流
        Workflow workflow = workflowMapper.findById(workflowId);
        if (workflow == null) {
            throw new BusinessException(ErrorCode.WORKFLOW_NOT_FOUND);
        }

        // 2. 校验发布状态
        if (!"PUBLISHED".equals(workflow.getStatus())) {
            throw new BusinessException(ErrorCode.WORKFLOW_NOT_PUBLISHED,
                    "工作流当前状态：" + workflow.getStatus() + "，只有 PUBLISHED 状态的工作流可以执行");
        }

        // 3. 加载节点和边，构建快照
        List<WorkflowNode> nodes = workflowNodeMapper.findByWorkflowId(workflowId);
        List<WorkflowEdge> edges = workflowEdgeMapper.findByWorkflowId(workflowId);
        Map<String, Object> snapshot = buildWorkflowSnapshot(workflow, nodes, edges);

        // 4. 创建执行记录
        WorkflowRun run = new WorkflowRun();
        run.setWorkflowId(workflowId);
        run.setWorkflowSnapshot(snapshot);
        run.setStatus("PENDING");
        run.setInput(input);
        run.setTriggeredBy(userId);
        run.setTotalTokens(0);

        workflowRunMapper.insert(run);
        log.info("创建工作流执行记录：runId={}, workflowId={}, userId={}", run.getId(), workflowId, userId);

        // 5. 发布 RUN_STARTED 事件（WebSocket 实时推送）
        // 事件发布采用 fire-and-forget 模式，失败不影响主流程
        publishRunEvent(run.getId(), WebSocketEventType.RUN_STARTED, workflow.getName());

        // 6. 异步执行（通过代理调用，确保 @Async 生效）
        self.executeRun(run.getId(), workflowId, input);

        return run.getId();
    }

    /**
     * 异步执行工作流。
     *
     * <p>执行流程：
     * <ol>
     *   <li>更新 workflow_run.status = "RUNNING"</li>
     *   <li>从 workflow_snapshot 加载 nodes 和 edges</li>
     *   <li>用 {@link DagParser#parse} 解析为 {@link ParsedDag}</li>
     *   <li>为每个节点创建 NodeRun 记录（status=PENDING），建立 nodeKey -> nodeRunId 映射</li>
     *   <li>构建 {@link NodeEventCallback}，回调中更新 node_run 状态</li>
     *   <li>调用 {@link Scheduler#schedule} 执行 DAG</li>
     *   <li>根据结果更新 workflow_run 终态和各 node_run 终态</li>
     * </ol>
     *
     * <p>异常处理：任何未捕获异常都会将 workflow_run 标记为 FAILED。
     *
     * @param runId      工作流执行记录 ID
     * @param workflowId 工作流 ID（用于从 DB 加载节点/边，快照加载失败时回退）
     * @param input      工作流输入文本
     */
    @Async
    public void executeRun(Long runId, Long workflowId, String input) {
        log.info("开始异步执行工作流：runId={}, workflowId={}", runId, workflowId);

        try {
            // 1. 更新状态为 RUNNING
            workflowRunMapper.updateStatus(runId, "RUNNING");

            // 2. 加载执行记录，从快照中恢复节点和边
            WorkflowRun run = workflowRunMapper.findById(runId);
            if (run == null) {
                log.error("执行记录不存在：runId={}", runId);
                return;
            }

            List<WorkflowNode> nodes;
            List<WorkflowEdge> edges;
            try {
                nodes = extractNodesFromSnapshot(run.getWorkflowSnapshot());
                edges = extractEdgesFromSnapshot(run.getWorkflowSnapshot());
            } catch (Exception e) {
                log.warn("从快照加载节点/边失败，回退到 DB 加载：runId={}", runId, e);
                nodes = workflowNodeMapper.findByWorkflowId(workflowId);
                edges = workflowEdgeMapper.findByWorkflowId(workflowId);
            }

            // 3. 解析 DAG
            ParsedDag parsedDag = DagParser.parse(nodes, edges);
            log.info("DAG 解析完成：runId={}, 节点数={}, 分层数={}",
                    runId, parsedDag.getTotalNodeCount(), parsedDag.getLayerCount());

            // 4. 为每个节点创建 NodeRun 记录，建立 nodeKey -> nodeRunId 映射
            Map<String, Long> nodeKeyToRunId = new ConcurrentHashMap<>();
            for (Map.Entry<String, WorkflowNode> entry : parsedDag.getNodes().entrySet()) {
                String nodeKey = entry.getKey();
                WorkflowNode node = entry.getValue();

                NodeRun nodeRun = new NodeRun();
                nodeRun.setWorkflowRunId(runId);
                nodeRun.setNodeKey(nodeKey);
                nodeRun.setAgentId(node.getAgentId());
                nodeRun.setStatus("PENDING");
                nodeRun.setRetryCount(0);

                nodeRunMapper.insert(nodeRun);
                nodeKeyToRunId.put(nodeKey, nodeRun.getId());
            }

            // 5. 构建事件回调
            NodeEventCallback callback = buildEventCallback(runId, nodeKeyToRunId);

            // 6. 为每个节点预构建 NodeExecutionRequest（含完整 Agent + MCP + LLM 配置）
            Map<String, NodeExecutionRequest> nodeRequests = buildNodeRequests(runId, parsedDag);

            // 7. 调度执行
            WorkflowExecutionResult result = scheduler.schedule(
                    runId, parsedDag, input, nodeRunner, contextManager, callback, nodeRequests);

            // 8. 更新各节点执行记录终态
            updateNodeRunResults(runId, nodeKeyToRunId, result);

            // 8.1 终止收尾：协作式终止发生在层间/重试边界，后续层节点从未开跑、
            // 记录停留在 PENDING——统一置为 TERMINATED，保证节点终态与 run 终态一致，
            // 审计页不会误判"仍有节点在等待执行"
            if ("TERMINATED".equals(result.getOverallStatus())) {
                int swept = nodeRunMapper.markPendingAsTerminated(runId, "工作流被终止时该节点未开跑");
                if (swept > 0) {
                    log.info("终止收尾：runId={} 将 {} 个未开跑节点置为 TERMINATED", runId, swept);
                }
            }

            // 9. 更新工作流执行记录终态
            updateRunFinalStatus(runId, result);

            // 10. 发布 RUN_FINISHED 事件（WebSocket 实时推送）
            publishRunFinishedEvent(runId, result.getOverallStatus(), run.getStartedAt(),
                    "FAILED".equals(result.getOverallStatus()) ? result.getErrorMsg() : null);

            log.info("工作流执行完成：runId={}, status={}", runId, result.getOverallStatus());

        } catch (Exception e) {
            log.error("工作流执行异常：runId={}", runId, e);
            String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            workflowRunMapper.updateFinishedAt(runId, "FAILED", "执行异常: " + errorMsg);
            // 异常路径也发布 RUN_FINISHED 事件（含 errorMsg）
            publishRunFinishedEvent(runId, "FAILED", null, "执行异常: " + errorMsg);
        }
    }

    /**
     * 终止工作流执行。
     *
     * <p>终止流程：
     * <ol>
     *   <li>加载 WorkflowRun，不存在抛 {@link ErrorCode#RUN_NOT_FOUND}</li>
     *   <li>校验权限：triggeredBy == userId 或用户是 ADMIN，否则抛 {@link ErrorCode#RUN_TERMINATE_FORBIDDEN}</li>
     *   <li>校验状态：status 必须是 RUNNING 或 PENDING，否则抛 {@link ErrorCode#RUN_ALREADY_FINISHED}</li>
     *   <li>调用 {@link Scheduler#terminate} 设置终止标志</li>
     * </ol>
     *
     * @param runId  工作流执行记录 ID
     * @param userId 请求终止的用户 ID
     * @throws BusinessException 当执行记录不存在、无权限或已结束时抛出对应错误码
     */
    public void terminateRun(Long runId, Long userId) {
        // 1. 加载执行记录
        WorkflowRun run = workflowRunMapper.findById(runId);
        if (run == null) {
            throw new BusinessException(ErrorCode.RUN_NOT_FOUND);
        }

        // 2. 校验权限
        boolean isOwner = run.getTriggeredBy() != null && run.getTriggeredBy().equals(userId);
        boolean isAdmin = permissionChecker.isAdmin();
        if (!isOwner && !isAdmin) {
            throw new BusinessException(ErrorCode.RUN_TERMINATE_FORBIDDEN);
        }

        // 3. 校验状态
        String status = run.getStatus();
        if (!"RUNNING".equals(status) && !"PENDING".equals(status)) {
            throw new BusinessException(ErrorCode.RUN_ALREADY_FINISHED,
                    "执行当前状态：" + status + "，只有 PENDING 或 RUNNING 状态的执行可以终止");
        }

        // 4. 调用调度器终止
        scheduler.terminate(runId, "用户主动终止");
        log.info("用户 {} 终止工作流执行：runId={}", userId, runId);
    }

    // ============ 私有方法 ============

    /**
     * 为 DAG 中每个节点预构建 NodeExecutionRequest，含完整 Agent + MCP + LLM 配置。
     *
     * <p>从数据库加载：
     * <ul>
     *   <li>{@link Agent}：系统提示词、LLM 供应商、模型、参数、重试、超时</li>
     *   <li>{@link LlmProviderConfig}：API Key（解密）、Base URL</li>
     *   <li>{@link AgentMcp} + {@link McpServer}：MCP 服务器配置列表</li>
     * </ul>
     *
     * <p>异常处理：单个节点配置加载失败时记录警告，使用基础配置（仅含 runId/nodeKey/agentId）兜底，
     * 避免单个节点失败导致整个工作流无法启动。
     *
     * @param runId    工作流执行 ID
     * @param parsedDag 解析后的 DAG
     * @return 节点 key -> 预构建的 NodeExecutionRequest
     */
    private Map<String, NodeExecutionRequest> buildNodeRequests(Long runId, ParsedDag parsedDag) {
        Map<String, NodeExecutionRequest> requests = new LinkedHashMap<>();
        for (Map.Entry<String, WorkflowNode> entry : parsedDag.getNodes().entrySet()) {
            String nodeKey = entry.getKey();
            WorkflowNode node = entry.getValue();
            try {
                NodeExecutionRequest request = buildSingleRequest(runId, nodeKey, node);
                requests.put(nodeKey, request);
            } catch (Exception e) {
                log.warn("节点 {} 配置加载失败，使用基础配置兜底：{}", nodeKey, e.getMessage());
                requests.put(nodeKey, NodeExecutionRequest.builder()
                        .runId(runId)
                        .nodeKey(nodeKey)
                        .agentId(node.getAgentId())
                        .build());
            }
        }
        return requests;
    }

    /**
     * 为单个节点构建完整的 NodeExecutionRequest。
     *
     * <p>配置来源与合并优先级（高 -> 低）：
     * <ol>
     *   <li>节点级覆写 {@code workflow_node.agent_override}（JSONB，可空）</li>
     *   <li>Agent 全局配置（{@code agent} 表）</li>
     * </ol>
     * 覆写值为 null / 空串 / 空白时严格回退全局值，不用空值覆盖有效配置。
     * {@code llmParams} 为按键合并（覆写项逐键覆盖，未覆盖的键保留 Agent 原值）。
     *
     * <p>注意：若覆写切换了 {@code llmProvider}，API Key / Base URL 也按覆写后的
     * Provider 加载（见步骤 2），保证密钥与供应商一致。
     *
     * @param runId   工作流执行 ID
     * @param nodeKey 节点标识
     * @param node    节点配置
     * @return 含完整配置的 NodeExecutionRequest
     */
    private NodeExecutionRequest buildSingleRequest(Long runId, String nodeKey, WorkflowNode node) {
        // 1. 加载 Agent 配置
        Agent agent = agentMapper.findById(node.getAgentId());
        if (agent == null) {
            throw new IllegalStateException("Agent 不存在：agentId=" + node.getAgentId());
        }

        // 1.1 应用节点级覆写（优先级：节点覆写 > Agent 全局配置）
        Map<String, Object> override = node.getAgentOverride();
        String systemPrompt = overrideString(override, "systemPrompt", agent.getSystemPrompt());
        String llmProvider = overrideString(override, "llmProvider", agent.getLlmProvider());
        String llmModel = overrideString(override, "llmModel", agent.getLlmModel());
        int retryCount = overrideInt(override, "retryCount",
                agent.getRetryCount() != null ? agent.getRetryCount() : 3);
        int timeoutMs = overrideInt(override, "timeoutMs",
                agent.getTimeoutMs() != null ? agent.getTimeoutMs() : 60000);
        // 执行模式优先级：节点覆写 > Agent 配置（agent 表 agent_type 列） > 默认 react
        String agentType = overrideString(override, "agentType",
                agent.getAgentType() != null ? agent.getAgentType() : "react");

        Map<String, Object> llmParams = new LinkedHashMap<>();
        if (agent.getLlmParams() != null) {
            llmParams.putAll(agent.getLlmParams());
        }
        overrideLlmParams(override, llmParams);

        // 2. 加载 LLM Provider 配置（解密 API Key，按覆写后的 Provider 加载）
        // 密钥来源约定：API Key 只存数据库（llm_provider_config 表），生产环境 Java 与 Python
        // 部署在不同目录、无法共享 .env，因此不存在环境变量兜底——缺失时直接快速失败，
        // 避免请求打到 Python Runtime 后才以模糊错误结束（仅 grpc 真实执行模式拦截，mock 模式放行）
        LlmProviderConfig providerConfig = llmProviderConfigMapper.findByProvider(llmProvider);
        String apiKey = null;
        String baseUrl = null;
        if (providerConfig != null) {
            try {
                apiKey = cryptoUtil.decrypt(providerConfig.getApiKeyEncrypted());
            } catch (Exception e) {
                log.warn("Agent {} 的 LLM API Key 解密失败：{}", agent.getId(), e.getMessage());
            }
            baseUrl = providerConfig.getBaseUrl();
        }

        // 2.0（路线 B：配置显式化，无运行时默认值解析）
        // 三项下发值均只来自数据库，Java 执行引擎不做任何目录默认值填充：
        //   - api_key / base_url：来自 llm_provider_config 表（种子行已带 baseUrl，保存密钥时加密落库）
        //   - model：节点覆写 > agent.llm_model（建 Agent 时 @NotBlank 强制必填）
        // Python Runtime 同样无本地兜底（三项缺一即报错），因此任一项为空即为配置错误。
        // 例外（V1.9.0 keyless）：免密钥供应商（如 Ollama 本地服务，keyless=TRUE）允许密钥为空，
        // 此时以占位符 "keyless" 下发——OpenAI 兼容协议要求 api_key 非空，Ollama 忽略该值；
        // Python 端无感知，保持三项必填零知识不变。

        // 2.1 快速失败（fail-fast）：grpc 真实执行模式下 Key（非 keyless）/ baseUrl / model 任一缺失，
        // 直接抛出带明确指引的错误，整个 run 标记 FAILED 并经 WebSocket 通知前端。
        // 注：isBlank 覆盖了"配置行存在但字段为空"的脏数据场景
        boolean keyless = providerConfig != null && Boolean.TRUE.equals(providerConfig.getKeyless());
        if (keyless && (apiKey == null || apiKey.isBlank())) {
            apiKey = "keyless";
        }
        if (nodeRunner instanceof GrpcNodeRunner) {
            if (apiKey == null || apiKey.isBlank()) {
                throw new IllegalStateException(String.format(
                        "节点 %s 引用的 Agent「%s」使用的 LLM 供应商「%s」未配置有效的 API Key，"
                                + "请在【LLM 供应商管理】页面为该供应商配置密钥后重试"
                                + "（密钥仅支持数据库存储，无环境变量兜底）",
                        nodeKey, agent.getName(), llmProvider));
            }
            if (baseUrl == null || baseUrl.isBlank()) {
                throw new IllegalStateException(String.format(
                        "节点 %s 引用的 Agent「%s」使用的 LLM 供应商「%s」未配置 Base URL，"
                                + "请在【LLM 供应商管理】页面配置后重试",
                        nodeKey, agent.getName(), llmProvider));
            }
            if (llmModel == null || llmModel.isBlank()) {
                throw new IllegalStateException(String.format(
                        "节点 %s 引用的 Agent「%s」未配置 LLM 模型，"
                                + "请在【Agent 管理】中为该 Agent 选择模型后重试",
                        nodeKey, agent.getName()));
            }
        }

        // 3. 加载 MCP 服务器配置（工具集仍来自 Agent 绑定，节点覆写不支持工具集）
        List<Map<String, Object>> mcpServers = loadMcpServers(agent.getId());

        // 4. 构建请求
        return NodeExecutionRequest.builder()
                .runId(runId)
                .nodeKey(nodeKey)
                .agentId(agent.getId())
                .systemPrompt(systemPrompt)
                .llmProvider(llmProvider)
                .llmModel(llmModel)
                .llmParams(llmParams)
                .retryCount(retryCount)
                .timeoutMs(timeoutMs)
                .apiKey(apiKey)
                .baseUrl(baseUrl)
                .agentType(agentType)
                .mcpServers(mcpServers)
                .build();
    }

    /**
     * 从节点覆写中取字符串值：值为 null / 非字符串 / 空白时回退默认值。
     */
    private String overrideString(Map<String, Object> override, String key, String fallback) {
        if (override == null) {
            return fallback;
        }
        Object value = override.get(key);
        if (value instanceof String s && !s.isBlank()) {
            return s;
        }
        return fallback;
    }

    /**
     * 从节点覆写中取整数值：值为 null / 非数值 / 非正数时回退默认值。
     */
    private int overrideInt(Map<String, Object> override, String key, int fallback) {
        if (override == null) {
            return fallback;
        }
        Object value = override.get(key);
        if (value instanceof Number number && number.intValue() > 0) {
            return number.intValue();
        }
        return fallback;
    }

    /**
     * 按键合并覆写的 LLM 参数：覆写项逐键覆盖目标 Map，未覆盖的键保留原值。
     */
    @SuppressWarnings("unchecked")
    private void overrideLlmParams(Map<String, Object> override, Map<String, Object> llmParams) {
        if (override == null) {
            return;
        }
        Object value = override.get("llmParams");
        if (value instanceof Map<?, ?> params) {
            llmParams.putAll((Map<String, Object>) params);
        }
    }

    /**
     * 加载 Agent 关联的 MCP 服务器配置列表。
     *
     * @param agentId Agent ID
     * @return MCP 服务器配置 Map 列表，无关联时返回空列表
     */
    private List<Map<String, Object>> loadMcpServers(Long agentId) {
        List<AgentMcp> associations = agentMcpMapper.findByAgentId(agentId);
        if (associations == null || associations.isEmpty()) {
            return new ArrayList<>();
        }

        List<Map<String, Object>> mcpServers = new ArrayList<>();
        for (AgentMcp association : associations) {
            McpServer mcpServer = mcpServerMapper.findById(association.getMcpServerId());
            if (mcpServer == null) {
                log.warn("MCP 服务器不存在：mcpServerId={}", association.getMcpServerId());
                continue;
            }
            if (Boolean.FALSE.equals(mcpServer.getEnabled())) {
                log.debug("跳过禁用的 MCP 服务器：{}", mcpServer.getName());
                continue;
            }

            Map<String, Object> config = new LinkedHashMap<>();
            config.put("name", mcpServer.getName());
            config.put("transportType", mcpServer.getTransportType());
            config.put("command", mcpServer.getCommand());
            config.put("args", mcpServer.getArgs());
            config.put("envVars", mcpServer.getEnvVars());
            config.put("url", mcpServer.getUrl());
            config.put("enabledTools", association.getEnabledTools());
            mcpServers.add(config);
        }
        return mcpServers;
    }

    /**
     * 构建工作流快照，包含工作流基本信息和节点/边列表。
     *
     * <p>快照结构：
     * <pre>{@code
     * {
     *   "workflow": { "id":1, "name":"...", "status":"PUBLISHED", "version":2, ... },
     *   "nodes": [ { "nodeKey":"researcher", "agentId":1, ... }, ... ],
     *   "edges": [ { "sourceNodeKey":"researcher", "targetNodeKey":"analyst", ... }, ... ]
     * }
     * }</pre>
     *
     * @param workflow 工作流实体
     * @param nodes    节点列表
     * @param edges    边列表
     * @return 快照 Map
     */
    private Map<String, Object> buildWorkflowSnapshot(Workflow workflow,
                                                      List<WorkflowNode> nodes,
                                                      List<WorkflowEdge> edges) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("workflow", objectMapper.convertValue(workflow, new TypeReference<Map<String, Object>>() {}));
        snapshot.put("nodes", objectMapper.convertValue(nodes, new TypeReference<List<Map<String, Object>>>() {}));
        snapshot.put("edges", objectMapper.convertValue(edges, new TypeReference<List<Map<String, Object>>>() {}));
        return snapshot;
    }

    /**
     * 从快照中提取节点列表。
     *
     * @param snapshot 工作流快照
     * @return 节点列表
     */
    @SuppressWarnings("unchecked")
    private List<WorkflowNode> extractNodesFromSnapshot(Map<String, Object> snapshot) {
        Object nodesObj = snapshot.get("nodes");
        if (nodesObj == null) {
            return new ArrayList<>();
        }
        return objectMapper.convertValue(nodesObj, new TypeReference<List<WorkflowNode>>() {});
    }

    /**
     * 从快照中提取边列表。
     *
     * @param snapshot 工作流快照
     * @return 边列表
     */
    @SuppressWarnings("unchecked")
    private List<WorkflowEdge> extractEdgesFromSnapshot(Map<String, Object> snapshot) {
        Object edgesObj = snapshot.get("edges");
        if (edgesObj == null) {
            return new ArrayList<>();
        }
        return objectMapper.convertValue(edgesObj, new TypeReference<List<WorkflowEdge>>() {});
    }

    /**
     * 构建节点事件回调，在节点执行过程中实时更新 node_run 状态。
     *
     * <p>回调行为：
     * <ul>
     *   <li>{@code onStatusChanged}：RUNNING 时更新 started_at；其他状态记录日志</li>
     *   <li>{@code onRetrying}：更新 retry_count 和状态为 RETRYING</li>
     *   <li>{@code onOutputChunk}：记录调试日志</li>
     *   <li>{@code onToolCalled}：记录调试日志</li>
     *   <li>{@code onLog}：转发到应用日志</li>
     * </ul>
     *
     * <p>终态（SUCCESS / FAILED / SKIPPED）由 {@link #updateNodeRunResults} 在调度完成后统一更新，
     * 回调中不处理终态，避免与最终结果更新冲突。
     *
     * @param runId         工作流执行记录 ID
     * @param nodeKeyToRunId 节点 key 到 node_run ID 的映射
     * @return 事件回调实例
     */
    private NodeEventCallback buildEventCallback(Long runId, Map<String, Long> nodeKeyToRunId) {
        return new NodeEventCallback() {
            @Override
            public void onOutputChunk(String nodeKey, String chunk) {
                log.debug("节点输出分片：runId={}, nodeKey={}, chunkLen={}", runId, nodeKey, chunk.length());
                // 发布 OUTPUT_CHUNK 事件（LLM 流式输出分片）
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("chunk", chunk);
                eventPublisher.publishEvent(WebSocketEventType.OUTPUT_CHUNK, runId, nodeKey, payload);
            }

            @Override
            public void onToolCalled(String nodeKey, String toolName, String args, String result) {
                log.debug("工具调用：runId={}, nodeKey={}, tool={}", runId, nodeKey, toolName);
                // 发布 TOOL_CALLED 事件
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("toolName", toolName);
                payload.put("args", args);
                payload.put("result", result);
                eventPublisher.publishEvent(WebSocketEventType.TOOL_CALLED, runId, nodeKey, payload);
            }

            @Override
            public void onStatusChanged(String nodeKey, String status) {
                // 委托给带 inputContext 的重载（SUCCESS/FAILED 等无输入上下文的状态传 null）
                onStatusChanged(nodeKey, status, null);
            }

            @Override
            public void onStatusChanged(String nodeKey, String status, String inputContext) {
                Long nodeRunId = nodeKeyToRunId.get(nodeKey);
                if (nodeRunId == null) {
                    log.warn("未找到节点执行记录：runId={}, nodeKey={}", runId, nodeKey);
                    return;
                }

                if ("RUNNING".equals(status)) {
                    nodeRunMapper.updateStartedAt(nodeRunId, "RUNNING");
                    log.debug("节点开始执行：runId={}, nodeKey={}", runId, nodeKey);
                    // 发布 NODE_STARTED 事件（含节点输入上下文，供前端流式期间展示输入，与 NODE_FINISHED 的 input 保持一致）
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("nodeRunId", nodeRunId);
                    payload.put("input", inputContext);
                    eventPublisher.publishEvent(WebSocketEventType.NODE_STARTED, runId, nodeKey, payload);
                }
            }

            @Override
            public void onLog(String nodeKey, String level, String message) {
                switch (level) {
                    case "ERROR" -> log.error("节点日志：runId={}, nodeKey={}, msg={}", runId, nodeKey, message);
                    case "WARN" -> log.warn("节点日志：runId={}, nodeKey={}, msg={}", runId, nodeKey, message);
                    default -> log.debug("节点日志：runId={}, nodeKey={}, msg={}", runId, nodeKey, message);
                }
                // 发布 LOG 事件
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("level", level);
                payload.put("message", message);
                eventPublisher.publishEvent(WebSocketEventType.LOG, runId, nodeKey, payload);
            }

            @Override
            public void onRetrying(String nodeKey, int retryCount, String reason) {
                Long nodeRunId = nodeKeyToRunId.get(nodeKey);
                if (nodeRunId == null) {
                    log.warn("未找到节点执行记录：runId={}, nodeKey={}", runId, nodeKey);
                    return;
                }
                nodeRunMapper.updateRetryCount(nodeRunId, retryCount, "RETRYING");
                log.info("节点重试：runId={}, nodeKey={}, retryCount={}, reason={}",
                        runId, nodeKey, retryCount, reason);
                // 发布 NODE_RETRYING 事件
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("retryCount", retryCount);
                payload.put("reason", reason);
                eventPublisher.publishEvent(WebSocketEventType.NODE_RETRYING, runId, nodeKey, payload);
            }
        };
    }

    /**
     * 根据调度结果更新各节点执行记录的终态。
     *
     * <p>遍历 {@link WorkflowExecutionResult#getNodeResults()}，根据每个节点的
     * {@link NodeResult#getStatus()} 更新 node_run 表：
     * <ul>
     *   <li>SUCCESS：更新 output、tokensUsed、toolCalls</li>
     *   <li>FAILED：更新 errorMsg</li>
     *   <li>SKIPPED：仅更新状态</li>
     * </ul>
     *
     * @param runId         工作流执行记录 ID
     * @param nodeKeyToRunId 节点 key 到 node_run ID 的映射
     * @param result        工作流执行结果
     */
    private void updateNodeRunResults(Long runId, Map<String, Long> nodeKeyToRunId,
                                      WorkflowExecutionResult result) {
        if (result.getNodeResults() == null) {
            return;
        }

        for (Map.Entry<String, NodeResult> entry : result.getNodeResults().entrySet()) {
            String nodeKey = entry.getKey();
            NodeResult nodeResult = entry.getValue();
            Long nodeRunId = nodeKeyToRunId.get(nodeKey);

            if (nodeRunId == null) {
                log.warn("未找到节点执行记录，跳过更新：runId={}, nodeKey={}", runId, nodeKey);
                continue;
            }

            String status = nodeResult.getStatus();
            // 把 String 类型的输入上下文包装为 Map，适配 NodeRun.inputContext 的 Map<String, Object> 类型
            // DB input_context 列是 JSONB，存结构为 {"input": "用户输入文本"}
            Map<String, Object> inputContextMap = buildInputContextMap(nodeResult.getInputContext());
            if ("SUCCESS".equals(status)) {
                Map<String, Object> tokensUsed = buildTokensUsedMap(nodeResult);
                Map<String, Object> toolCallsMap = buildToolCallsMap(nodeResult);
                nodeRunMapper.updateResult(nodeRunId, "SUCCESS",
                        nodeResult.getOutput(), inputContextMap,
                        tokensUsed, toolCallsMap, null);
                // 发布 NODE_FINISHED 事件
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("status", "SUCCESS");
                payload.put("output", nodeResult.getOutput());
                payload.put("input", nodeResult.getInputContext());
                payload.put("tokensUsed", buildTokensUsedMap(nodeResult));
                payload.put("durationMs", nodeResult.getDurationMs());
                eventPublisher.publishEvent(WebSocketEventType.NODE_FINISHED, runId, nodeKey, payload);
            } else if ("FAILED".equals(status)) {
                nodeRunMapper.updateResult(nodeRunId, "FAILED",
                        null, inputContextMap,
                        null, null, nodeResult.getErrorMsg());
                // 发布 NODE_FAILED 事件
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("errorMsg", nodeResult.getErrorMsg());
                payload.put("input", nodeResult.getInputContext());
                eventPublisher.publishEvent(WebSocketEventType.NODE_FAILED, runId, nodeKey, payload);
            } else if ("TERMINATED".equals(status)) {
                // 节点执行到一半被用户终止（协作式终止在重试轮次边界生效）
                nodeRunMapper.updateResult(nodeRunId, "TERMINATED",
                        null, inputContextMap,
                        null, null, nodeResult.getErrorMsg());
                // 发布 NODE_FAILED 事件携带终止信息，前端实时视图同步节点终态
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("errorMsg", nodeResult.getErrorMsg());
                payload.put("terminated", true);
                eventPublisher.publishEvent(WebSocketEventType.NODE_FAILED, runId, nodeKey, payload);
            } else if ("SKIPPED".equals(status)) {
                nodeRunMapper.updateStatus(nodeRunId, "SKIPPED");
            }
        }
    }

    /**
     * 根据调度结果更新工作流执行记录的终态。
     *
     * @param runId  工作流执行记录 ID
     * @param result 工作流执行结果
     */
    private void updateRunFinalStatus(Long runId, WorkflowExecutionResult result) {
        String overallStatus = result.getOverallStatus();

        switch (overallStatus) {
            case "SUCCESS" -> {
                // 提取终末节点输出作为工作流输出
                String output = extractFinalOutput(result);
                workflowRunMapper.updateOutput(runId, output, result.getTotalTokens());
                workflowRunMapper.updateFinishedAt(runId, "SUCCESS", null);
            }
            case "FAILED" -> {
                workflowRunMapper.updateFinishedAt(runId, "FAILED", result.getErrorMsg());
            }
            case "TERMINATED" -> {
                workflowRunMapper.updateFinishedAt(runId, "TERMINATED", result.getErrorMsg());
            }
            default -> {
                log.warn("未知的执行结果状态：runId={}, status={}", runId, overallStatus);
                workflowRunMapper.updateFinishedAt(runId, "FAILED", "未知执行状态: " + overallStatus);
            }
        }
    }

    /**
     * 提取工作流最终输出（取拓扑序最后一个成功节点的输出）。
     *
     * @param result 工作流执行结果
     * @return 最终输出文本，无成功节点时返回空字符串
     */
    private String extractFinalOutput(WorkflowExecutionResult result) {
        if (result.getNodeResults() == null || result.getNodeResults().isEmpty()) {
            return "";
        }

        String finalOutput = "";
        for (Map.Entry<String, NodeResult> entry : result.getNodeResults().entrySet()) {
            NodeResult nodeResult = entry.getValue();
            if ("SUCCESS".equals(nodeResult.getStatus()) && nodeResult.getOutput() != null) {
                finalOutput = nodeResult.getOutput();
            }
        }
        return finalOutput;
    }

    /**
     * 从 NodeResult 构建 token 用量明细 Map。
     *
     * @param nodeResult 节点执行结果
     * @return token 用量 Map，含 prompt_tokens / completion_tokens / total_tokens
     */
    private Map<String, Object> buildTokensUsedMap(NodeResult nodeResult) {
        Map<String, Object> tokensUsed = new LinkedHashMap<>();
        tokensUsed.put("prompt_tokens", nodeResult.getPromptTokens());
        tokensUsed.put("completion_tokens", nodeResult.getCompletionTokens());
        tokensUsed.put("total_tokens", nodeResult.getTotalTokens());
        return tokensUsed;
    }

    /**
     * 将 String 类型的输入上下文包装为 Map，适配 NodeRun.inputContext 的 Map<String, Object> 类型。
     *
     * <p>DB 的 input_context 列是 JSONB，存结构为 {@code {"input": "用户输入文本"}}。
     * NodeResult.inputContext 是 String（纯文本输入），需要包装为 Map 后才能通过
     * JsonObjectMapTypeHandler 序列化为 JSONB。
     *
     * @param inputContext String 类型的输入文本，可为 null
     * @return Map 包装的输入上下文；输入为 null/空时返回空 Map
     */
    private Map<String, Object> buildInputContextMap(String inputContext) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (inputContext != null && !inputContext.isEmpty()) {
            map.put("input", inputContext);
        }
        return map;
    }

    /**
     * 从 NodeResult 构建工具调用记录 Map。
     *
     * @param nodeResult 节点执行结果
     * @return 工具调用 Map，无工具调用时返回空 Map
     */
    private Map<String, Object> buildToolCallsMap(NodeResult nodeResult) {
        Map<String, Object> toolCalls = new LinkedHashMap<>();
        if (nodeResult.getToolCalls() != null && !nodeResult.getToolCalls().isEmpty()) {
            toolCalls.put("calls", nodeResult.getToolCalls());
            toolCalls.put("count", nodeResult.getToolCalls().size());
        }
        return toolCalls;
    }

    /**
     * 发布工作流级事件（RUN_STARTED / RUN_FINISHED）。
     * 事件发布采用 fire-and-forget 模式，失败不影响主流程。
     *
     * @param runId      工作流执行记录 ID
     * @param eventType  事件类型（RUN_STARTED / RUN_FINISHED）
     * @param workflowName 工作流名称（RUN_STARTED 时传入）
     */
    private void publishRunEvent(Long runId, WebSocketEventType eventType, String workflowName) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", runId);
        if (workflowName != null) {
            payload.put("workflowName", workflowName);
        }
        payload.put("startedAt", OffsetDateTime.now().toString());
        eventPublisher.publishEvent(eventType, runId, null, payload);
    }

    /**
     * 发布 RUN_FINISHED 事件（含执行时长）。
     *
     * @param runId      工作流执行记录 ID
     * @param status     最终状态（SUCCESS / FAILED / TERMINATED）
     * @param startedAt  开始时间（用于计算执行时长）
     */
    private void publishRunFinishedEvent(Long runId, String status, OffsetDateTime startedAt) {
        publishRunFinishedEvent(runId, status, startedAt, null);
    }

    /**
     * 发布 RUN_FINISHED 事件（含 errorMsg）。
     */
    private void publishRunFinishedEvent(Long runId, String status, OffsetDateTime startedAt, String errorMsg) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", runId);
        payload.put("status", status);
        payload.put("finishedAt", OffsetDateTime.now().toString());
        if (errorMsg != null) {
            payload.put("errorMsg", errorMsg);
        }
        if (startedAt != null) {
            long durationMs = Duration.between(startedAt, OffsetDateTime.now()).toMillis();
            payload.put("durationMs", durationMs);
        }
        eventPublisher.publishEvent(WebSocketEventType.RUN_FINISHED, runId, null, payload);
    }

    /**
     * 发布 RUN_FINISHED 事件（重载，无 startedAt，用于异常路径）。
     *
     * @param runId    工作流执行记录 ID
     * @param eventType 事件类型
     * @param status   最终状态
     * @param nodeKey  节点标识（工作流级事件传 null）
     */
    private void publishRunEvent(Long runId, WebSocketEventType eventType, String status, String nodeKey) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", runId);
        payload.put("status", status);
        payload.put("finishedAt", OffsetDateTime.now().toString());
        eventPublisher.publishEvent(eventType, runId, nodeKey, payload);
    }
}
