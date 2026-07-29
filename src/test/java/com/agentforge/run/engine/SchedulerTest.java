package com.agentforge.run.engine;

import com.agentforge.workflow.entity.WorkflowEdge;
import com.agentforge.workflow.entity.WorkflowNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Scheduler 单元测试，覆盖分层并发调度的核心场景。
 *
 * <p>测试维度：
 * <ul>
 *   <li>单节点成功：1 层 1 节点，验证 SUCCESS</li>
 *   <li>线性 DAG：A->B->C，验证按序执行</li>
 *   <li>菱形 DAG 并发：A->B, A->C, B->D, C->D，验证 B 和 C 并发</li>
 *   <li>节点失败重试成功：第一次失败第二次成功，验证重试后 SUCCESS</li>
 *   <li>节点失败不可重试：errorMsg 含 "invalid"，整个工作流 FAILED</li>
 *   <li>终止执行：terminate 后返回 TERMINATED</li>
 *   <li>超时：节点超时后 FAILED</li>
 * </ul>
 *
 * <p>使用真实的 {@link MockNodeRunner}（非 Mockito mock）执行节点，
 * 用 Mockito mock {@link ContextManager}（避免 Redis 依赖）。
 * 重试退避设为 10ms 避免测试缓慢。
 */
@ExtendWith(MockitoExtension.class)
class SchedulerTest {

    @Mock
    private ContextManager contextManager;

    private MockNodeRunner mockNodeRunner;
    private ExecutorService executor;
    private Scheduler scheduler;

    /** 测试用短超时和短退避 */
    private static final long TEST_TIMEOUT_MS = 10_000L;
    private static final long TEST_BACKOFF_MS = 10L;
    private static final int TEST_RETRY_COUNT = 3;

    @BeforeEach
    void setUp() {
        mockNodeRunner = new MockNodeRunner();
        executor = Executors.newFixedThreadPool(8);
        scheduler = new Scheduler(executor, TEST_TIMEOUT_MS, TEST_BACKOFF_MS, TEST_RETRY_COUNT);
    }

    @AfterEach
    void tearDown() {
        mockNodeRunner.shutdown();
        executor.shutdownNow();
    }

    @Test
    @DisplayName("单节点成功：1 层 1 节点，MockNodeRunner 返回 SUCCESS，结果 SUCCESS")
    void schedule_singleNodeSuccess_shouldReturnSuccess() {
        List<WorkflowNode> nodes = List.of(node("A"));
        List<WorkflowEdge> edges = List.of();
        ParsedDag dag = DagParser.parse(nodes, edges);

        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.success("output-A"));
        when(contextManager.buildContext(eq(1L), eq("A"), eq(dag), anyString()))
                .thenReturn("input-A");

        WorkflowExecutionResult result = scheduler.schedule(
                1L, dag, "workflow-input", mockNodeRunner, contextManager,
                NodeEventCallback.INSTANCE);

        assertEquals("SUCCESS", result.getOverallStatus());
        assertNotNull(result.getNodeResults());
        NodeResult nodeResult = result.getNodeResults().get("A");
        assertNotNull(nodeResult);
        assertEquals("SUCCESS", nodeResult.getStatus());
        assertEquals("output-A", nodeResult.getOutput());
        assertTrue(result.getTotalTokens() > 0);
        verify(contextManager).recordNodeOutput(1L, "A", "output-A");
    }

    @Test
    @DisplayName("线性 DAG：A->B->C，3 层按序执行，结果 SUCCESS")
    void schedule_linearDag_shouldExecuteInOrder() {
        List<WorkflowNode> nodes = List.of(node("A"), node("B"), node("C"));
        List<WorkflowEdge> edges = List.of(edge("A", "B"), edge("B", "C"));
        ParsedDag dag = DagParser.parse(nodes, edges);

        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.success("outA"));
        mockNodeRunner.setBehavior("B", MockNodeRunner.MockBehavior.success("outB"));
        mockNodeRunner.setBehavior("C", MockNodeRunner.MockBehavior.success("outC"));
        when(contextManager.buildContext(anyLong(), anyString(), any(), anyString()))
                .thenReturn("context");

        WorkflowExecutionResult result = scheduler.schedule(
                1L, dag, "workflow-input", mockNodeRunner, contextManager,
                NodeEventCallback.INSTANCE);

        assertEquals("SUCCESS", result.getOverallStatus());
        assertEquals(3, result.getNodeResults().size());
        assertEquals("SUCCESS", result.getNodeResults().get("A").getStatus());
        assertEquals("SUCCESS", result.getNodeResults().get("B").getStatus());
        assertEquals("SUCCESS", result.getNodeResults().get("C").getStatus());
        // 验证每个节点都记录了输出
        verify(contextManager).recordNodeOutput(1L, "A", "outA");
        verify(contextManager).recordNodeOutput(1L, "B", "outB");
        verify(contextManager).recordNodeOutput(1L, "C", "outC");
    }

    @Test
    @DisplayName("菱形 DAG 并发：A->B, A->C, B->D, C->D，验证 B 和 C 并发执行")
    void schedule_diamondDag_shouldExecuteBandCConcurrently() throws Exception {
        List<WorkflowNode> nodes = List.of(node("A"), node("B"), node("C"), node("D"));
        List<WorkflowEdge> edges = List.of(
                edge("A", "B"), edge("A", "C"),
                edge("B", "D"), edge("C", "D")
        );
        ParsedDag dag = DagParser.parse(nodes, edges);

        // B 和 C 设置较长延迟（300ms），用于验证并发
        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.success("outA"));
        mockNodeRunner.setBehavior("B", MockNodeRunner.MockBehavior.builder()
                .shouldFail(false).output("outB").delayMs(300).build());
        mockNodeRunner.setBehavior("C", MockNodeRunner.MockBehavior.builder()
                .shouldFail(false).output("outC").delayMs(300).build());
        mockNodeRunner.setBehavior("D", MockNodeRunner.MockBehavior.success("outD"));
        when(contextManager.buildContext(anyLong(), anyString(), any(), anyString()))
                .thenReturn("context");

        // 用 CountDownLatch 验证 B 和 C 并发启动
        // RUNNING 回调在延迟后触发：并发时都在 ~300ms 触发，串行时在 300ms 和 600ms
        Set<String> runningNodes = ConcurrentHashMap.newKeySet();
        CountDownLatch bothRunning = new CountDownLatch(2);
        NodeEventCallback callback = new NodeEventCallback() {
            @Override
            public void onOutputChunk(String nodeKey, String chunk) { }

            @Override
            public void onToolCalled(String nodeKey, String toolName, String args, String result) { }

            @Override
            public void onStatusChanged(String nodeKey, String status) {
                if ("RUNNING".equals(status) && ("B".equals(nodeKey) || "C".equals(nodeKey))) {
                    if (runningNodes.add(nodeKey)) {
                        bothRunning.countDown();
                    }
                }
            }

            @Override
            public void onLog(String nodeKey, String level, String message) { }

            @Override
            public void onRetrying(String nodeKey, int retryCount, String reason) { }
        };

        // 在单独线程中执行 schedule（避免阻塞主线程）
        CompletableFuture<WorkflowExecutionResult> scheduleFuture = CompletableFuture.supplyAsync(
                () -> scheduler.schedule(1L, dag, "workflow-input", mockNodeRunner,
                        contextManager, callback),
                executor);

        // 等待 B 和 C 都进入 RUNNING：并发时 ~300ms，串行时 ~600ms
        // 超时 450ms 足以区分并发（300ms）和串行（600ms）
        assertTrue(bothRunning.await(450, TimeUnit.MILLISECONDS),
                "B 和 C 应在 450ms 内并发进入 RUNNING 状态");

        WorkflowExecutionResult result = scheduleFuture.get(15, TimeUnit.SECONDS);

        assertEquals("SUCCESS", result.getOverallStatus());
        assertEquals("outB", result.getNodeResults().get("B").getOutput());
        assertEquals("outC", result.getNodeResults().get("C").getOutput());
    }

    @Test
    @DisplayName("节点失败重试成功：MockNodeRunner 第一次失败第二次成功，验证重试后 SUCCESS")
    void schedule_nodeFailsThenRetries_shouldReturnSuccess() {
        List<WorkflowNode> nodes = List.of(node("A"));
        List<WorkflowEdge> edges = List.of();
        ParsedDag dag = DagParser.parse(nodes, edges);

        // failAttempts=1：第一次失败，第二次成功
        MockNodeRunner.MockBehavior behavior = MockNodeRunner.MockBehavior.builder()
                .shouldFail(true)
                .failAttempts(1)
                .errorMsg("transient network error")
                .output("recovered output")
                .delayMs(50)
                .build();
        mockNodeRunner.setBehavior("A", behavior);
        when(contextManager.buildContext(anyLong(), anyString(), any(), anyString()))
                .thenReturn("context");

        // 用 RecordingCallback 捕获重试事件
        RecordingCallback callback = new RecordingCallback();

        WorkflowExecutionResult result = scheduler.schedule(
                1L, dag, "workflow-input", mockNodeRunner, contextManager, callback);

        assertEquals("SUCCESS", result.getOverallStatus());
        assertEquals("recovered output", result.getNodeResults().get("A").getOutput());
        // 验证触发了重试回调
        assertFalse(callback.retryEvents.isEmpty(), "应触发 onRetrying 回调");
        assertEquals(1, callback.retryEvents.size());
        assertEquals("A", callback.retryEvents.get(0).nodeKey);
        assertEquals(1, callback.retryEvents.get(0).retryCount);
    }

    @Test
    @DisplayName("节点失败不可重试：errorMsg='invalid argument'，整个工作流 FAILED")
    void schedule_nonRetryableFailure_shouldReturnFailed() {
        List<WorkflowNode> nodes = List.of(node("A"));
        List<WorkflowEdge> edges = List.of();
        ParsedDag dag = DagParser.parse(nodes, edges);

        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.fail("invalid argument"));
        when(contextManager.buildContext(anyLong(), anyString(), any(), anyString()))
                .thenReturn("context");

        WorkflowExecutionResult result = scheduler.schedule(
                1L, dag, "workflow-input", mockNodeRunner, contextManager,
                NodeEventCallback.INSTANCE);

        assertEquals("FAILED", result.getOverallStatus());
        assertNotNull(result.getErrorMsg());
        assertTrue(result.getErrorMsg().contains("invalid argument"));
        NodeResult nodeResult = result.getNodeResults().get("A");
        assertNotNull(nodeResult);
        assertEquals("FAILED", nodeResult.getStatus());
        // 不应记录失败节点的输出
        verify(contextManager, never()).recordNodeOutput(anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("终止执行：terminate 后返回 TERMINATED")
    void schedule_terminate_shouldReturnTerminated() throws Exception {
        // 使用 3 层线性 DAG：A -> B -> C
        List<WorkflowNode> nodes = List.of(node("A"), node("B"), node("C"));
        List<WorkflowEdge> edges = List.of(edge("A", "B"), edge("B", "C"));
        ParsedDag dag = DagParser.parse(nodes, edges);

        // B 设置较长延迟，给 terminate 留时间
        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.success("outA"));
        mockNodeRunner.setBehavior("B", MockNodeRunner.MockBehavior.builder()
                .shouldFail(false).output("outB").delayMs(500).build());
        mockNodeRunner.setBehavior("C", MockNodeRunner.MockBehavior.success("outC"));
        when(contextManager.buildContext(anyLong(), anyString(), any(), anyString()))
                .thenReturn("context");

        // 在单独线程中执行 schedule
        CompletableFuture<WorkflowExecutionResult> scheduleFuture = CompletableFuture.supplyAsync(
                () -> scheduler.schedule(1L, dag, "workflow-input", mockNodeRunner,
                        contextManager, NodeEventCallback.INSTANCE),
                executor);

        // 等待一小段时间让 A 执行完，B 开始执行时发起终止
        Thread.sleep(150);
        scheduler.terminate(1L, "用户手动终止");

        WorkflowExecutionResult result = scheduleFuture.get(15, TimeUnit.SECONDS);

        // 结果应为 TERMINATED（B 正在执行时收到终止，B 完成后下一层检查到终止标志）
        assertEquals("TERMINATED", result.getOverallStatus());
        // A 应该已经成功执行
        assertNotNull(result.getNodeResults().get("A"));
        assertEquals("SUCCESS", result.getNodeResults().get("A").getStatus());
    }

    @Test
    @DisplayName("超时：节点执行超过超时时间后 FAILED")
    void schedule_nodeTimeout_shouldReturnFailed() {
        // 使用独立的 Scheduler，超时设为 50ms
        Scheduler timeoutScheduler = new Scheduler(executor, 50L, 10L, 0);

        List<WorkflowNode> nodes = List.of(node("A"));
        List<WorkflowEdge> edges = List.of();
        ParsedDag dag = DagParser.parse(nodes, edges);

        // 节点延迟 500ms，远超 50ms 超时
        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.builder()
                .shouldFail(false).output("outA").delayMs(500).build());
        when(contextManager.buildContext(anyLong(), anyString(), any(), anyString()))
                .thenReturn("context");

        WorkflowExecutionResult result = timeoutScheduler.schedule(
                1L, dag, "workflow-input", mockNodeRunner, contextManager,
                NodeEventCallback.INSTANCE);

        assertEquals("FAILED", result.getOverallStatus());
        assertNotNull(result.getErrorMsg());
        assertTrue(result.getErrorMsg().contains("超时") || result.getErrorMsg().contains("timeout"),
                "错误信息应包含超时相关描述");
    }

    // ============ 辅助方法 ============

    /**
     * 创建测试用 WorkflowNode，默认 ALL 策略。
     */
    private WorkflowNode node(String key) {
        WorkflowNode node = new WorkflowNode();
        node.setNodeKey(key);
        node.setInputStrategy("ALL");
        node.setPositionX(0);
        node.setPositionY(0);
        return node;
    }

    /**
     * 创建测试用 WorkflowEdge。
     */
    private WorkflowEdge edge(String source, String target) {
        WorkflowEdge edge = new WorkflowEdge();
        edge.setSourceNodeKey(source);
        edge.setTargetNodeKey(target);
        return edge;
    }

    // ============ 测试辅助类 ============

    /**
     * 记录重试事件的回调。
     */
    private static class RecordingCallback implements NodeEventCallback {
        final List<RetryEvent> retryEvents = new java.util.ArrayList<>();

        @Override
        public void onOutputChunk(String nodeKey, String chunk) { }

        @Override
        public void onToolCalled(String nodeKey, String toolName, String args, String result) { }

        @Override
        public void onStatusChanged(String nodeKey, String status) { }

        @Override
        public void onLog(String nodeKey, String level, String message) { }

        @Override
        public void onRetrying(String nodeKey, int retryCount, String reason) {
            retryEvents.add(new RetryEvent(nodeKey, retryCount, reason));
        }

        private static class RetryEvent {
            final String nodeKey;
            final int retryCount;
            final String reason;

            RetryEvent(String nodeKey, int retryCount, String reason) {
                this.nodeKey = nodeKey;
                this.retryCount = retryCount;
                this.reason = reason;
            }
        }
    }
}
