package com.agentforge.run.engine;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MockNodeRunner 单元测试，覆盖成功执行、失败执行、事件回调、失败后重试成功四种场景。
 *
 * <p>测试维度：
 * <ul>
 *   <li>成功执行：配置 success 行为，验证返回 SUCCESS 且 output 正确</li>
 *   <li>失败执行：配置 fail 行为，验证返回 FAILED 且 errorMsg 正确</li>
 *   <li>事件回调：验证 onStatusChanged 和 onOutputChunk 被正确调用</li>
 *   <li>失败后重试成功：配置 failAttempts=1，验证第一次失败、第二次成功</li>
 * </ul>
 *
 * <p>直接实例化 {@link MockNodeRunner}，不启动 Spring 上下文。
 * 使用 {@link CompletableFuture#get} 等待异步执行完成，超时 5 秒。
 */
class MockNodeRunnerTest {

    private MockNodeRunner mockNodeRunner;

    @BeforeEach
    void setUp() {
        mockNodeRunner = new MockNodeRunner();
    }

    @AfterEach
    void tearDown() {
        mockNodeRunner.shutdown();
    }

    @Test
    @DisplayName("成功执行：配置 success 行为，execute 应返回 SUCCESS 且 output 正确")
    void execute_success_shouldReturnSuccessResult() throws Exception {
        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.success("hello"));

        NodeExecutionRequest request = buildRequest("A");
        CompletableFuture<NodeResult> future = mockNodeRunner.execute(request,
                NodeEventCallback.INSTANCE);

        NodeResult result = future.get(5, TimeUnit.SECONDS);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals("hello", result.getOutput());
        assertNull(result.getErrorMsg());
        assertEquals(100, result.getPromptTokens());
        assertEquals(200, result.getCompletionTokens());
        assertEquals(300, result.getTotalTokens());
    }

    @Test
    @DisplayName("失败执行：配置 fail 行为，execute 应返回 FAILED 且 errorMsg 正确")
    void execute_fail_shouldReturnFailedResult() throws Exception {
        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.fail("network error"));

        NodeExecutionRequest request = buildRequest("A");
        CompletableFuture<NodeResult> future = mockNodeRunner.execute(request,
                NodeEventCallback.INSTANCE);

        NodeResult result = future.get(5, TimeUnit.SECONDS);

        assertEquals("FAILED", result.getStatus());
        assertEquals("network error", result.getErrorMsg());
        assertNull(result.getOutput());
    }

    @Test
    @DisplayName("事件回调：execute 应触发 onStatusChanged(RUNNING)、onOutputChunk、onStatusChanged(SUCCESS)")
    void execute_shouldTriggerEventCallbacks() throws Exception {
        mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.success("hello"));

        RecordingCallback callback = new RecordingCallback();
        NodeExecutionRequest request = buildRequest("A");

        // 用 CountDownLatch 等待 CompletableFuture 完成
        CompletableFuture<NodeResult> future = mockNodeRunner.execute(request, callback);
        future.get(5, TimeUnit.SECONDS);

        // 验证状态变更回调：应包含 RUNNING 和 SUCCESS
        List<String> statusChanges = callback.statusChanges;
        assertTrue(statusChanges.contains("RUNNING"), "应触发 onStatusChanged(RUNNING)");
        assertTrue(statusChanges.contains("SUCCESS"), "应触发 onStatusChanged(SUCCESS)");
        assertEquals(2, statusChanges.size(), "应触发 2 次状态变更");

        // 验证输出分片回调
        List<String> outputChunks = callback.outputChunks;
        assertEquals(1, outputChunks.size(), "应触发 1 次 onOutputChunk");
        assertEquals("hello", outputChunks.get(0));
    }

    @Test
    @DisplayName("失败后重试成功：failAttempts=1，第一次 FAILED，第二次 SUCCESS")
    void execute_failAttempts1_firstFailThenSuccess() throws Exception {
        MockNodeRunner.MockBehavior behavior = MockNodeRunner.MockBehavior.builder()
                .shouldFail(true)
                .failAttempts(1)
                .errorMsg("transient error")
                .output("recovered output")
                .delayMs(50)
                .build();
        mockNodeRunner.setBehavior("A", behavior);

        NodeExecutionRequest request = buildRequest("A");

        // 第一次执行：应失败
        CompletableFuture<NodeResult> future1 = mockNodeRunner.execute(request,
                NodeEventCallback.INSTANCE);
        NodeResult result1 = future1.get(5, TimeUnit.SECONDS);

        assertEquals("FAILED", result1.getStatus());
        assertEquals("transient error", result1.getErrorMsg());

        // 第二次执行：currentAttempt 已递增到 1，1 >= failAttempts(1)，应成功
        CompletableFuture<NodeResult> future2 = mockNodeRunner.execute(request,
                NodeEventCallback.INSTANCE);
        NodeResult result2 = future2.get(5, TimeUnit.SECONDS);

        assertEquals("SUCCESS", result2.getStatus());
        assertEquals("recovered output", result2.getOutput());
    }

    // ============ 辅助方法 ============

    /**
     * 构建测试用 NodeExecutionRequest。
     *
     * @param nodeKey 节点标识
     * @return 包含最小必要字段的请求
     */
    private NodeExecutionRequest buildRequest(String nodeKey) {
        return NodeExecutionRequest.builder()
                .runId(1L)
                .nodeKey(nodeKey)
                .agentId(1L)
                .systemPrompt("test prompt")
                .llmProvider("mock")
                .llmModel("mock-model")
                .retryCount(3)
                .timeoutMs(60000)
                .inputContext("test input")
                .build();
    }

    // ============ 测试辅助类 ============

    /**
     * 记录事件回调的测试替身，将所有回调事件收集到线程安全列表中供断言。
     */
    private static class RecordingCallback implements NodeEventCallback {

        final List<String> statusChanges = Collections.synchronizedList(new ArrayList<>());
        final List<String> outputChunks = Collections.synchronizedList(new ArrayList<>());
        final List<String> logs = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void onOutputChunk(String nodeKey, String chunk) {
            outputChunks.add(chunk);
        }

        @Override
        public void onToolCalled(String nodeKey, String toolName, String args, String result) {
        }

        @Override
        public void onStatusChanged(String nodeKey, String status) {
            statusChanges.add(status);
        }

        @Override
        public void onLog(String nodeKey, String level, String message) {
            logs.add(level + ":" + message);
        }

        @Override
        public void onRetrying(String nodeKey, int retryCount, String reason) {
        }
    }
}
