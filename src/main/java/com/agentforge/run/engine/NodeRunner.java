package com.agentforge.run.engine;

import java.util.concurrent.CompletableFuture;

/**
 * 节点执行器接口，负责执行单个工作流节点。
 *
 * <p>每个节点对应一个 Agent，NodeRunner 负责调用 LLM（或 MCP 工具）完成节点执行，
 * 并通过 {@link NodeEventCallback} 实时推送执行事件（输出分片、工具调用、状态变更等）。
 *
 * <p>执行是异步的，返回 {@link CompletableFuture}，调用方可通过回调或 future 获取结果。
 * 实现类负责处理重试逻辑（基于 {@link NodeExecutionRequest#getRetryCount}）、
 * 超时控制（基于 {@link NodeExecutionRequest#getTimeoutMs}）。
 *
 * <p>当前阶段提供 {@link MockNodeRunner} 用于工作流引擎的端到端联调，
 * 后续阶段将实现真实 LLM 调用的 NodeRunner。
 */
public interface NodeRunner {

    /**
     * 异步执行单个工作流节点。
     *
     * <p>执行流程：
     * <ol>
     *   <li>根据 request 中的 agentId、systemPrompt、llmProvider 等配置初始化 Agent</li>
     *   <li>将 inputContext 作为用户输入传递给 LLM</li>
     *   <li>执行过程中通过 callback 推送事件（onOutputChunk、onToolCalled、onStatusChanged 等）</li>
     *   <li>返回包含输出文本、token 用量、执行时长的 {@link NodeResult}</li>
     * </ol>
     *
     * @param request  节点执行请求，包含 Agent 配置、LLM 参数、输入上下文等
     * @param callback 事件回调，用于实时推送执行事件；不需要回调时传 {@link NodeEventCallback.NoOpNodeEventCallback#INSTANCE}
     * @return 异步执行结果 Future，完成后包含 {@link NodeResult}
     */
    CompletableFuture<NodeResult> execute(NodeExecutionRequest request, NodeEventCallback callback);
}
