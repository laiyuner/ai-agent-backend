package com.agentforge.run.grpc;

import com.agentforge.grpc.AgentConfig;
import com.agentforge.grpc.AgentRuntimeGrpc;
import com.agentforge.grpc.ChunkResult;
import com.agentforge.grpc.ExecuteNodeRequest;
import com.agentforge.grpc.ExecuteNodeResponse;
import com.agentforge.grpc.FinalResult;
import com.agentforge.grpc.McpServerConfig;
import com.agentforge.grpc.ToolCallEvent;
import com.agentforge.run.engine.NodeEventCallback;
import com.agentforge.run.engine.NodeExecutionRequest;
import com.agentforge.run.engine.NodeResult;
import com.agentforge.run.engine.NodeRunner;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 基于 gRPC 的 NodeRunner 实现。
 *
 * <p>通过 gRPC server-side streaming 调用 Python Agent 服务，
 * 把 Java 侧的 {@link NodeExecutionRequest} 转换为 gRPC 请求，
 * 把 Python 侧的流式响应转换为 {@link NodeResult}。
 *
 * <p>通信协议：
 * <ul>
 *   <li>Java 发送 {@link ExecuteNodeRequest}（含 Agent 配置、输入上下文、MCP 配置）</li>
 *   <li>Python 流式返回多个 {@link ExecuteNodeResponse}（chunk / tool_call / final / error）</li>
 *   <li>Java 用 {@link StreamObserver} 接收响应，桥接到 {@link CompletableFuture}</li>
 * </ul>
 *
 * <p>错误处理：
 * <ul>
 *   <li>Python 返回 error 事件：转为 {@link NodeResult#failed}</li>
 *   <li>gRPC 异常：根据 {@link GrpcExceptionClassifier#isRetryable} 判断是否可重试，
 *       错误信息中包含 "RETRYABLE" 标记便于 Scheduler 重试逻辑识别</li>
 *   <li>超时：通过 {@code stub.withDeadlineAfter} 控制，超时后 future 异常完成</li>
 * </ul>
 *
 * <p>通过 {@code @ConditionalOnProperty} 控制：仅当
 * {@code agentforge.node-runner.type=grpc} 时生效。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "agentforge.node-runner.type", havingValue = "grpc")
public class GrpcNodeRunner implements NodeRunner {

    /** gRPC Channel（线程安全，可被多个 stub 共享） */
    private final ManagedChannel channel;

    /** gRPC 配置属性 */
    private final GrpcNodeRunnerProperties properties;

    /**
     * 构造器注入 Channel 和配置。
     *
     * @param channel    gRPC ManagedChannel（由 {@link GrpcClientConfig} 创建）
     * @param properties gRPC 配置属性
     */
    public GrpcNodeRunner(ManagedChannel channel, GrpcNodeRunnerProperties properties) {
        this.channel = channel;
        this.properties = properties;
        log.info("GrpcNodeRunner 已初始化，连接到 {}:{}",
                properties.getHost(), properties.getPort());
    }

    /**
     * 异步执行单个节点（gRPC 实现）。
     *
     * <p>执行流程：
     * <ol>
     *   <li>构建 {@link ExecuteNodeRequest}（含 Agent 配置、输入上下文、MCP 配置）</li>
     *   <li>创建 async stub，设置 deadline</li>
     *   <li>用 {@link StreamObserver} 接收流式响应</li>
     *   <li>chunk 事件：回调 {@link NodeEventCallback#onOutputChunk}</li>
     *   <li>tool_call 事件：回调 {@link NodeEventCallback#onToolCalled}</li>
     *   <li>final 事件：complete future with {@link NodeResult#success}</li>
     *   <li>error 事件：complete future with {@link NodeResult#failed}</li>
     * </ol>
     *
     * @param request  节点执行请求
     * @param callback 事件回调
     * @return 异步执行结果 Future
     */
    @Override
    public CompletableFuture<NodeResult> execute(NodeExecutionRequest request, NodeEventCallback callback) {
        String nodeKey = request.getNodeKey();
        log.info("gRPC 调用节点执行：runId={}, nodeKey={}, agentId={}",
                request.getRunId(), nodeKey, request.getAgentId());

        // 通知节点开始执行（与 MockNodeRunner 行为对齐）
        // 触发 WorkflowExecutorService.onStatusChanged("RUNNING", inputContext)，更新 started_at 并发布含 input 的 NODE_STARTED 事件
        callback.onStatusChanged(nodeKey, "RUNNING", request.getInputContext());

        // 构建 gRPC 请求
        ExecuteNodeRequest grpcRequest = buildGrpcRequest(request);

        // 创建 async stub，设置 deadline
        // 优先使用 Agent 配置的 timeoutMs，兜底用全局 grpc.deadline-ms
        // Agent 的 timeoutMs 反映了不同 Agent 的实际耗时差异（如搜索类 Agent 需要更长时间）
        long effectiveTimeout = request.getTimeoutMs() > 0
                ? request.getTimeoutMs()
                : properties.getDeadlineMs();
        AgentRuntimeGrpc.AgentRuntimeStub stub = AgentRuntimeGrpc.newStub(channel)
                .withDeadlineAfter(effectiveTimeout, TimeUnit.MILLISECONDS);

        // 创建 future 和响应观察者
        CompletableFuture<NodeResult> future = new CompletableFuture<>();
        StringBuilder outputAccumulator = new StringBuilder();
        List<Map<String, Object>> toolCalls = new ArrayList<>();
        long startTime = System.currentTimeMillis();

        StreamObserver<ExecuteNodeResponse> responseObserver = new StreamObserver<>() {
            @Override
            public void onNext(ExecuteNodeResponse response) {
                handleResponse(response, nodeKey, callback, outputAccumulator, toolCalls, future, startTime);
            }

            @Override
            public void onError(Throwable throwable) {
                handleError(throwable, nodeKey, future, startTime);
            }

            @Override
            public void onCompleted() {
                // 如果 final 事件已 complete future，此调用无效
                // 如果没有 final 事件就 completed（异常情况），用累积输出构造结果
                if (!future.isDone()) {
                    long durationMs = System.currentTimeMillis() - startTime;
                    String output = outputAccumulator.toString();
                    if (output.isEmpty()) {
                        log.warn("gRPC 流完成但未收到 final 事件：nodeKey={}", nodeKey);
                        future.complete(NodeResult.failed("未收到最终结果", durationMs));
                    } else {
                        log.warn("gRPC 流完成但未收到 final 事件，使用累积输出：nodeKey={}", nodeKey);
                        future.complete(NodeResult.success(output, 0, 0, 0, durationMs));
                    }
                }
            }
        };

        // 发起 gRPC 调用
        stub.executeNode(grpcRequest, responseObserver);

        return future;
    }

    // ============ 私有方法 ============

    /**
     * 构建gRPC 请求。
     *
     * @param request Java 侧节点执行请求
     * @return gRPC ExecuteNodeRequest
     */
    private ExecuteNodeRequest buildGrpcRequest(NodeExecutionRequest request) {
        AgentConfig.Builder agentConfigBuilder = AgentConfig.newBuilder()
                .setSystemPrompt(nullToEmpty(request.getSystemPrompt()))
                .setLlmProvider(nullToEmpty(request.getLlmProvider()))
                .setLlmModel(nullToEmpty(request.getLlmModel()))
                .setRetryCount(request.getRetryCount())
                .setTimeoutMs(request.getTimeoutMs())
                .setAgentType(nullToEmpty(request.getAgentType()));

        // API Key 和 Base URL（gRPC 调用需要）
        if (request.getApiKey() != null) {
            agentConfigBuilder.setApiKey(request.getApiKey());
        }
        if (request.getBaseUrl() != null) {
            agentConfigBuilder.setBaseUrl(request.getBaseUrl());
        }

        // LLM 参数（Map<String, Object> -> Map<String, String>）
        if (request.getLlmParams() != null) {
            for (Map.Entry<String, Object> entry : request.getLlmParams().entrySet()) {
                agentConfigBuilder.putLlmParams(entry.getKey(), String.valueOf(entry.getValue()));
            }
        }

        ExecuteNodeRequest.Builder requestBuilder = ExecuteNodeRequest.newBuilder()
                .setRunId(request.getRunId())
                .setNodeKey(nullToEmpty(request.getNodeKey()))
                .setAgentConfig(agentConfigBuilder.build())
                .setInput(nullToEmpty(request.getInputContext()))
                .setTimeoutMs(request.getTimeoutMs());

        // MCP 服务器配置（3b 阶段为空，3c 阶段填充）
        if (request.getMcpServers() != null) {
            for (Map<String, Object> mcpConfig : request.getMcpServers()) {
                requestBuilder.addMcpServers(buildMcpServerConfig(mcpConfig));
            }
        }

        return requestBuilder.build();
    }

    /**
     * 构建 MCP 服务器配置。
     *
     * <p>3c 阶段新增：把 {@code enabledTools}（工具白名单）填入 proto。
     * 空列表表示启用该 MCP 服务器的全部工具；非空列表表示仅启用列出的工具。
     *
     * @param mcpConfig MCP 配置 Map（来自 WorkflowExecutorService.loadMcpServers）
     * @return gRPC McpServerConfig
     */
    @SuppressWarnings("unchecked")
    private McpServerConfig buildMcpServerConfig(Map<String, Object> mcpConfig) {
        McpServerConfig.Builder builder = McpServerConfig.newBuilder()
                .setName(nullToEmpty((String) mcpConfig.get("name")))
                .setTransportType(nullToEmpty((String) mcpConfig.get("transportType")))
                .setCommand(nullToEmpty((String) mcpConfig.get("command")))
                .setUrl(nullToEmpty((String) mcpConfig.get("url")));

        // args 列表
        Object argsObj = mcpConfig.get("args");
        if (argsObj instanceof List) {
            for (Object arg : (List<?>) argsObj) {
                builder.addArgs(String.valueOf(arg));
            }
        }

        // 环境变量
        Object envVarsObj = mcpConfig.get("envVars");
        if (envVarsObj instanceof Map) {
            for (Map.Entry<String, Object> entry : ((Map<String, Object>) envVarsObj).entrySet()) {
                builder.putEnvVars(entry.getKey(), String.valueOf(entry.getValue()));
            }
        }

        // 3c 新增：enabled_tools 工具白名单（来自 agent_mcp.enabled_tools JSONB 字段）
        // 空列表或不设置表示启用全部工具；非空列表表示仅启用列出的工具
        Object enabledToolsObj = mcpConfig.get("enabledTools");
        if (enabledToolsObj instanceof List) {
            for (Object toolName : (List<?>) enabledToolsObj) {
                builder.addEnabledTools(String.valueOf(toolName));
            }
        }

        return builder.build();
    }

    /**
     * 处理 gRPC 响应消息。
     *
     * @param response         gRPC 响应
     * @param nodeKey          节点标识
     * @param callback         事件回调
     * @param outputAccumulator 输出累积器
     * @param toolCalls        工具调用记录列表
     * @param future           完成 Future
     * @param startTime        开始时间戳
     */
    private void handleResponse(ExecuteNodeResponse response, String nodeKey,
                                NodeEventCallback callback, StringBuilder outputAccumulator,
                                List<Map<String, Object>> toolCalls,
                                CompletableFuture<NodeResult> future, long startTime) {
        switch (response.getPayloadCase()) {
            case CHUNK -> {
                ChunkResult chunk = response.getChunk();
                String text = chunk.getText();
                outputAccumulator.append(text);
                callback.onOutputChunk(nodeKey, text);
            }
            case TOOL_CALL -> {
                ToolCallEvent tc = response.getToolCall();
                callback.onToolCalled(nodeKey, tc.getToolName(), tc.getArgs(), tc.getResult());
                // 记录工具调用（result 为空时表示开始，非空时表示结束，这里只记录非空的完整记录）
                if (!tc.getResult().isEmpty()) {
                    Map<String, Object> toolCallRecord = new LinkedHashMap<>();
                    toolCallRecord.put("tool_name", tc.getToolName());
                    toolCallRecord.put("args", tc.getArgs());
                    toolCallRecord.put("result", tc.getResult());
                    toolCalls.add(toolCallRecord);
                }
            }
            case FINAL -> {
                FinalResult fr = response.getFinal();
                long durationMs = System.currentTimeMillis() - startTime;
                NodeResult result = NodeResult.success(
                        fr.getOutput(),
                        fr.getPromptTokens(),
                        fr.getCompletionTokens(),
                        fr.getTotalTokens(),
                        fr.getDurationMs() > 0 ? fr.getDurationMs() : durationMs
                );
                // 用 Python 返回的工具调用记录覆盖（更完整）
                if (fr.getToolCallsCount() > 0) {
                    List<Map<String, Object>> finalToolCalls = new ArrayList<>();
                    for (com.agentforge.grpc.ToolCallRecord tcRecord : fr.getToolCallsList()) {
                        Map<String, Object> record = new LinkedHashMap<>();
                        record.put("tool_name", tcRecord.getToolName());
                        record.put("args", tcRecord.getArgs());
                        record.put("result", tcRecord.getResult());
                        finalToolCalls.add(record);
                    }
                    result.setToolCalls(finalToolCalls);
                } else if (!toolCalls.isEmpty()) {
                    result.setToolCalls(toolCalls);
                }
                callback.onStatusChanged(nodeKey, "SUCCESS");
                future.complete(result);
            }
            case ERROR -> {
                long durationMs = System.currentTimeMillis() - startTime;
                com.agentforge.grpc.ErrorResult err = response.getError();
                log.warn("节点 {} 执行失败（Python 返回 error）：{}", nodeKey, err.getMessage());
                callback.onLog(nodeKey, "ERROR", err.getMessage());
                callback.onStatusChanged(nodeKey, "FAILED");
                future.complete(NodeResult.failed(err.getMessage(), durationMs));
            }
            case PAYLOAD_NOT_SET -> log.warn("节点 {} 收到未知 payload 类型", nodeKey);
        }
    }

    /**
     * 处理 gRPC 异常。
     *
     * <p>错误分类：
     * <ul>
     *   <li>可重试错误（UNAVAILABLE/DEADLINE_EXCEEDED/RESOURCE_EXHAUSTED）：
     *       错误信息前缀 "[RETRYABLE]"，便于 Scheduler 识别</li>
     *   <li>不可重试错误：直接返回失败结果</li>
     * </ul>
     *
     * @param throwable 异常
     * @param nodeKey   节点标识
     * @param future    完成 Future
     * @param startTime 开始时间戳
     */
    private void handleError(Throwable throwable, String nodeKey,
                             CompletableFuture<NodeResult> future, long startTime) {
        long durationMs = System.currentTimeMillis() - startTime;
        Status.Code code = GrpcExceptionClassifier.extractCode(throwable);
        boolean retryable = GrpcExceptionClassifier.isRetryable(code);
        String errorMsg = buildErrorMessage(throwable, code, retryable);

        log.warn("节点 {} gRPC 调用失败：code={}, retryable={}, error={}",
                nodeKey, code, retryable, throwable.getMessage());

        future.complete(NodeResult.failed(errorMsg, durationMs));
    }

    /**
     * 构建错误信息。
     *
     * <p>可重试错误前缀 "[RETRYABLE]"，便于 Scheduler 的 RetryPolicy 识别。
     *
     * @param throwable 异常
     * @param code      gRPC 状态码
     * @param retryable 是否可重试
     * @return 错误信息字符串
     */
    private String buildErrorMessage(Throwable throwable, Status.Code code, boolean retryable) {
        String message = throwable.getMessage();
        if (throwable instanceof StatusRuntimeException sre) {
            message = sre.getStatus().getDescription();
        }
        String prefix = retryable ? "[RETRYABLE] " : "";
        return prefix + "gRPC 调用失败 (" + code + "): " + message;
    }

    /**
     * null 转空字符串。
     *
     * @param s 输入字符串
     * @return 非空字符串
     */
    private String nullToEmpty(String s) {
        return s != null ? s : "";
    }
}
