package com.agentforge.run.engine;

import com.agentforge.workflow.entity.WorkflowNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 分层并发调度器。
 *
 * <p>按 {@link ParsedDag#getLayers()} 的分层顺序执行工作流，同一层内的节点
 * 并发执行，层间串行等待。支持节点级重试（指数退避）、条件跳过、超时控制和
 * 主动终止。
 *
 * <p>调度流程：
 * <ol>
 *   <li>注册终止标志 {@code cancelFlags.put(runId, false)}</li>
 *   <li>逐层执行：
 *     <ul>
 *       <li>检查终止标志，若已终止则返回 {@link WorkflowExecutionResult#terminated}</li>
 *       <li>当前层所有节点并发提交到线程池执行（含条件检查、重试逻辑）</li>
 *       <li>等待本层所有节点完成（{@code CompletableFuture.allOf().join()}）</li>
 *       <li>处理结果：成功则记录输出、累加 token；失败则返回
 *           {@link WorkflowExecutionResult#failed}</li>
 *     </ul>
 *   </li>
 *   <li>所有层成功完成，返回 {@link WorkflowExecutionResult#success}</li>
 *   <li>finally 中清理终止标志</li>
 * </ol>
 *
 * <p>重试逻辑（节点级，在 {@link #executeNodeWithRetry} 中实现）：
 * <ul>
 *   <li>使用 {@link RetryPolicy} 判断可重试性和退避延迟</li>
 *   <li>每次执行通过 {@code future.get(timeoutMs, MILLISECONDS)} 控制超时</li>
 *   <li>超时或失败时检查 {@link RetryPolicy#isRetryable} 和 {@link RetryPolicy#canRetry}</li>
 *   <li>重试前回调 {@link NodeEventCallback#onRetrying} 并指数退避等待</li>
 * </ul>
 *
 * <p>条件分支（MVP 简化）：节点 {@code condition} 非空且 {@code workflowInput}
 * 不包含 condition 关键词时，跳过该节点（状态 SKIPPED）。
 *
 * <p>线程安全：{@code cancelFlags} 使用 {@link ConcurrentHashMap}，
 * 每个 runId 对应一个 {@link AtomicBoolean}。
 */
@Component
public class Scheduler {

    private static final Logger log = LoggerFactory.getLogger(Scheduler.class);

    /** 默认单次执行超时（毫秒），来自 Agent 配置的默认值 */
    private static final long DEFAULT_TIMEOUT_MS = 60_000L;

    /** 默认重试退避基础延迟（毫秒） */
    private static final long DEFAULT_RETRY_BACKOFF_MS = 1_000L;

    /** 默认最大重试次数，来自 Agent 配置的默认值 */
    private static final int DEFAULT_RETRY_COUNT = 3;

    /** 调度线程池，执行分层并发任务 */
    private final ExecutorService executor;

    /** 单次执行超时（毫秒） */
    private final long defaultTimeoutMs;

    /** 重试退避基础延迟（毫秒） */
    private final long retryBackoffMs;

    /** 默认最大重试次数 */
    private final int defaultRetryCount;

    /** 每个 runId 对应的终止标志 */
    private final Map<Long, AtomicBoolean> cancelFlags = new ConcurrentHashMap<>();

    /**
     * Spring 构造器，使用默认参数。
     *
     * @param executor 名为 "schedulerExecutor" 的线程池
     */
    @Autowired
    public Scheduler(@Qualifier("schedulerExecutor") ExecutorService executor) {
        this(executor, DEFAULT_TIMEOUT_MS, DEFAULT_RETRY_BACKOFF_MS, DEFAULT_RETRY_COUNT);
    }

    /**
     * 测试构造器，允许自定义超时和重试参数。
     *
     * @param executor        调度线程池
     * @param defaultTimeoutMs 单次执行超时（毫秒）
     * @param retryBackoffMs   重试退避基础延迟（毫秒）
     * @param defaultRetryCount 默认最大重试次数
     */
    Scheduler(ExecutorService executor, long defaultTimeoutMs,
              long retryBackoffMs, int defaultRetryCount) {
        this.executor = executor;
        this.defaultTimeoutMs = defaultTimeoutMs;
        this.retryBackoffMs = retryBackoffMs;
        this.defaultRetryCount = defaultRetryCount;
    }

    /**
     * 调度执行 DAG（重载方法，不传 nodeRequests，内部传空 Map 走兜底逻辑）。
     *
     * <p>用于向后兼容，仅含基础字段的请求会被构造（runId/nodeKey/agentId + 默认 retryCount/timeoutMs）。
     * 新代码应使用 {@link #schedule(Long, ParsedDag, String, NodeRunner, ContextManager, NodeEventCallback, Map)}。
     *
     * @param runId           工作流执行 ID
     * @param parsedDag       解析后的 DAG
     * @param workflowInput   工作流输入文本
     * @param nodeRunner      节点执行器
     * @param contextManager  上下文管理器
     * @param callback        事件回调
     * @return 工作流执行结果
     */
    public WorkflowExecutionResult schedule(Long runId, ParsedDag parsedDag,
                                            String workflowInput, NodeRunner nodeRunner,
                                            ContextManager contextManager,
                                            NodeEventCallback callback) {
        return schedule(runId, parsedDag, workflowInput, nodeRunner,
                contextManager, callback, java.util.Collections.emptyMap());
    }

    /**
     * 调度执行 DAG。
     *
     * <p>按分层顺序执行，同层节点并发，层间串行。任一节点失败（不可重试或重试耗尽）
     * 时整个工作流失败。任一层开始前检查终止标志。
     *
     * @param runId           工作流执行 ID
     * @param parsedDag       解析后的 DAG
     * @param workflowInput   工作流输入文本
     * @param nodeRunner      节点执行器
     * @param contextManager  上下文管理器
     * @param callback        事件回调
     * @param nodeRequests    节点 key -> 预构建的 NodeExecutionRequest（含完整 Agent 配置）
     * @return 工作流执行结果
     */
    public WorkflowExecutionResult schedule(Long runId, ParsedDag parsedDag,
                                            String workflowInput, NodeRunner nodeRunner,
                                            ContextManager contextManager,
                                            NodeEventCallback callback,
                                            Map<String, NodeExecutionRequest> nodeRequests) {
        // 用 putIfAbsent：如果 terminate 已提前设置了 true 标志，保留它而非覆盖为 false
        cancelFlags.putIfAbsent(runId, new AtomicBoolean(false));
        Map<String, NodeResult> results = new LinkedHashMap<>();
        int totalTokens = 0;

        try {
            for (List<String> layer : parsedDag.getLayers()) {
                // 检查终止标志
                if (isCancelled(runId)) {
                    log.info("工作流 runId={} 已终止", runId);
                    return WorkflowExecutionResult.terminated("用户终止", results);
                }

                // 并发提交当前层所有节点
                Map<String, CompletableFuture<NodeResult>> layerFutures = new LinkedHashMap<>();
                for (String nodeKey : layer) {
                    WorkflowNode node = parsedDag.getNodes().get(nodeKey);

                    // 条件检查（MVP 简化）
                    if (shouldSkip(node, workflowInput)) {
                        results.put(nodeKey, NodeResult.builder().status("SKIPPED").build());
                        continue;
                    }

                    // 获取预构建的请求
                    NodeExecutionRequest request = nodeRequests.get(nodeKey);
                    if (request == null) {
                        // 兜底：如果未预构建，使用旧逻辑构造（仅含基础字段）
                        request = NodeExecutionRequest.builder()
                                .runId(runId)
                                .nodeKey(nodeKey)
                                .agentId(node.getAgentId())
                                .retryCount(defaultRetryCount)
                                .timeoutMs((int) defaultTimeoutMs)
                                .build();
                    }

                    final NodeExecutionRequest finalRequest = request;
                    CompletableFuture<NodeResult> future = CompletableFuture.supplyAsync(
                            () -> executeNodeWithRetry(runId, nodeKey, finalRequest, parsedDag,
                                    workflowInput, nodeRunner, contextManager, callback),
                            executor);
                    layerFutures.put(nodeKey, future);
                }

                // 等待本层所有节点完成
                CompletableFuture.allOf(layerFutures.values().toArray(new CompletableFuture[0])).join();

                // 处理本层结果
                for (Map.Entry<String, CompletableFuture<NodeResult>> entry : layerFutures.entrySet()) {
                    String nodeKey = entry.getKey();
                    NodeResult result = entry.getValue().join();
                    results.put(nodeKey, result);

                    if ("SUCCESS".equals(result.getStatus())) {
                        totalTokens += result.getTotalTokens();
                        contextManager.recordNodeOutput(runId, nodeKey, result.getOutput());
                    } else if ("FAILED".equals(result.getStatus())) {
                        String errorMsg = "节点 " + nodeKey + " 执行失败: " + result.getErrorMsg();
                        log.warn("工作流 runId={} 失败: {}", runId, errorMsg);
                        return WorkflowExecutionResult.failed(errorMsg, results);
                    }
                    // SKIPPED: 不记录输出，不累加 token
                }
            }

            log.info("工作流 runId={} 执行成功, totalTokens={}", runId, totalTokens);
            return WorkflowExecutionResult.success(results, totalTokens);
        } finally {
            cancelFlags.remove(runId);
        }
    }

    /**
     * 终止指定工作流执行。
     *
     * <p>设置终止标志后，下一次层开始前会检测到并返回 TERMINATED。
     * 正在执行的节点不会被中断。
     *
     * @param runId  工作流执行 ID
     * @param reason 终止原因
     */
    public void terminate(Long runId, String reason) {
        // 即使 schedule 还没开始（@Async 延迟），也创建标志并设为 true
        // schedule 开始时用 putIfAbsent 保留此标志
        cancelFlags.computeIfAbsent(runId, k -> new AtomicBoolean(false)).set(true);
        log.info("工作流 runId={} 收到终止请求: {}", runId, reason);
    }

    // ============ 私有方法 ============

    /**
     * 带重试的节点执行。
     *
     * <p>执行流程：
     * <ol>
     *   <li>从预构建的 request 中获取 retryCount 和 timeoutMs（覆盖默认值）</li>
     *   <li>用 contextManager 构建输入上下文，覆盖 request 中的 inputContext</li>
     *   <li>调用 nodeRunner.execute，通过 future.get(timeout) 控制超时</li>
     *   <li>成功则返回；失败则检查可重试性</li>
     *   <li>可重试时回调 onRetrying，指数退避等待后重试</li>
     *   <li>不可重试或重试耗尽时返回失败结果</li>
     * </ol>
     *
     * @param runId          工作流执行 ID
     * @param nodeKey        节点标识
     * @param request        预构建的节点执行请求（含 Agent 配置）
     * @param parsedDag      解析后的 DAG
     * @param workflowInput  工作流输入
     * @param nodeRunner     节点执行器
     * @param contextManager 上下文管理器
     * @param callback       事件回调
     * @return 节点执行结果
     */
    private NodeResult executeNodeWithRetry(Long runId, String nodeKey,
                                            NodeExecutionRequest request,
                                            ParsedDag parsedDag, String workflowInput,
                                            NodeRunner nodeRunner, ContextManager contextManager,
                                            NodeEventCallback callback) {
        // 从 request 中获取 retryCount 和 timeoutMs（覆盖默认值）
        int maxRetry = request.getRetryCount() > 0 ? request.getRetryCount() : defaultRetryCount;
        long timeoutMs = request.getTimeoutMs() > 0 ? request.getTimeoutMs() : defaultTimeoutMs;

        // 构建输入上下文（覆盖 request 中的 inputContext，因为需要实时聚合上游输出）
        String inputContext = contextManager.buildContext(runId, nodeKey, parsedDag, workflowInput);
        request.setInputContext(inputContext);

        // 保存 inputContext，用于执行完成后写入 node_run 表
        final String finalInputContext = inputContext;

        RetryPolicy policy = new RetryPolicy(maxRetry, retryBackoffMs);
        int attempt = 0;

        while (true) {
            // 检查终止：状态用 TERMINATED（而非 SKIPPED）以区分"执行到一半被用户终止"
            // 与"条件不满足被跳过"——审计场景下两者语义完全不同
            if (isCancelled(runId)) {
                return NodeResult.builder().status("TERMINATED").errorMsg("执行被用户终止").build();
            }

            // 异步执行节点
            CompletableFuture<NodeResult> future = nodeRunner.execute(request, callback);

            NodeResult result;
            try {
                result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                result = NodeResult.failed("[RETRYABLE] 执行超时", timeoutMs);
                log.warn("节点 {} 执行超时（{}ms）", nodeKey, timeoutMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                result = NodeResult.failed("执行被中断", timeoutMs);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                result = NodeResult.failed("执行异常: " + cause.getMessage(), timeoutMs);
                log.warn("节点 {} 执行异常: {}", nodeKey, cause.getMessage());
            }

            // 成功则返回
            if ("SUCCESS".equals(result.getStatus())) {
                result.setInputContext(finalInputContext);
                return result;
            }

            // 检查是否可重试
            if (!policy.isRetryable(result.getErrorMsg())) {
                log.debug("节点 {} 失败不可重试: {}", nodeKey, result.getErrorMsg());
                result.setInputContext(finalInputContext);
                return result;
            }

            if (!policy.canRetry(attempt)) {
                log.debug("节点 {} 重试次数耗尽（{}/{}）", nodeKey, attempt, maxRetry);
                result.setInputContext(finalInputContext);
                return result;
            }

            // 回调并等待退避后重试
            callback.onRetrying(nodeKey, attempt + 1, result.getErrorMsg());
            try {
                long delay = policy.getNextRetryDelay(attempt);
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return NodeResult.failed("重试等待被中断", timeoutMs);
            }
            attempt++;
        }
    }

    /**
     * 检查工作流是否已终止。
     *
     * @param runId 工作流执行 ID
     * @return true 表示已终止
     */
    private boolean isCancelled(Long runId) {
        AtomicBoolean flag = cancelFlags.get(runId);
        return flag != null && flag.get();
    }

    /**
     * 判断节点是否应跳过（条件分支，MVP 简化）。
     *
     * <p>规则：节点 condition 非空且 workflowInput 不包含 condition 关键词时跳过。
     *
     * @param node          节点配置
     * @param workflowInput 工作流输入
     * @return true 表示跳过该节点
     */
    private boolean shouldSkip(WorkflowNode node, String workflowInput) {
        String condition = node.getCondition();
        if (condition == null || condition.isBlank()) {
            return false;
        }
        if (workflowInput == null) {
            return true;
        }
        return !workflowInput.contains(condition);
    }
}
