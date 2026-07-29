package com.agentforge.run.engine;

import jakarta.annotation.PreDestroy;
import lombok.Builder;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Mock 节点执行器，用于工作流引擎端到端联调。
 *
 * <p>不调用真实 LLM，而是根据预配置的 {@link MockBehavior} 模拟节点执行行为
 * （延迟、成功、失败、重试），支持按 nodeKey 配置不同的执行行为。
 *
 * <p>使用方式：
 * <pre>{@code
 * // 配置节点 A 成功输出 "hello"
 * mockNodeRunner.setBehavior("A", MockNodeRunner.MockBehavior.success("hello"));
 *
 * // 配置节点 B 总是失败
 * mockNodeRunner.setBehavior("B", MockNodeRunner.MockBehavior.fail("network error"));
 *
 * // 执行
 * CompletableFuture<NodeResult> future = mockNodeRunner.execute(request, callback);
 * NodeResult result = future.get(5, TimeUnit.SECONDS);
 *
 * // 清理行为配置
 * mockNodeRunner.clearBehaviors();
 * }</pre>
 *
 * <p>线程安全：behaviors 使用 {@link ConcurrentHashMap}，{@link MockBehavior} 的
 * currentAttempt 递增通过 synchronized 保护。
 */
@Component
@ConditionalOnProperty(name = "agentforge.node-runner.type", havingValue = "mock", matchIfMissing = true)
public class MockNodeRunner implements NodeRunner {

    private static final Logger log = LoggerFactory.getLogger(MockNodeRunner.class);

    /** 默认执行延迟（毫秒） */
    private static final long DEFAULT_DELAY_MS = 100;

    /** 默认 prompt token 数（Mock 填充值） */
    private static final int DEFAULT_PROMPT_TOKENS = 100;

    /** 默认 completion token 数（Mock 填充值） */
    private static final int DEFAULT_COMPLETION_TOKENS = 200;

    /** 默认总 token 数（Mock 填充值） */
    private static final int DEFAULT_TOTAL_TOKENS = 300;

    /** 调度线程池，用于异步延迟执行 */
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4);

    /** nodeKey -> 行为配置 */
    private final Map<String, MockBehavior> behaviors = new ConcurrentHashMap<>();

    /**
     * 设置节点行为配置。
     *
     * @param nodeKey  节点标识
     * @param behavior Mock 行为配置
     */
    public void setBehavior(String nodeKey, MockBehavior behavior) {
        behaviors.put(nodeKey, behavior);
    }

    /**
     * 清除所有节点行为配置。
     */
    public void clearBehaviors() {
        behaviors.clear();
    }

    /**
     * 异步执行节点（Mock 实现）。
     *
     * <p>执行流程：
     * <ol>
     *   <li>获取 nodeKey 对应的 {@link MockBehavior}（未配置则使用默认行为）</li>
     *   <li>用 {@link ScheduledExecutorService} 延迟 delayMs 后执行</li>
     *   <li>回调 onStatusChanged(nodeKey, "RUNNING")</li>
     *   <li>若 shouldFail 且未达到 failAttempts 阈值：回调 onLog，返回 FAILED 结果</li>
     *   <li>否则：回调 onOutputChunk + onStatusChanged("SUCCESS")，返回 SUCCESS 结果</li>
     * </ol>
     *
     * @param request  节点执行请求
     * @param callback 事件回调
     * @return 异步执行结果 Future
     */
    @Override
    public CompletableFuture<NodeResult> execute(NodeExecutionRequest request, NodeEventCallback callback) {
        String nodeKey = request.getNodeKey();
        MockBehavior behavior = behaviors.getOrDefault(nodeKey, buildDefaultBehavior(nodeKey));
        // 节点输入上下文由 Scheduler 在调用前设置到 request，此处取出随 NODE_STARTED 事件发布
        final String inputContext = request.getInputContext();

        return CompletableFuture.supplyAsync(() -> {
            try {
                Thread.sleep(behavior.getDelayMs());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Mock execution interrupted", e);
            }
            return doExecute(nodeKey, behavior, callback, inputContext);
        }, scheduler);
    }

    /**
     * 销毁时关闭调度线程池。
     */
    @PreDestroy
    public void shutdown() {
        log.info("Shutting down MockNodeRunner scheduler");
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    // ============ 私有方法 ============

    /**
     * 执行 Mock 逻辑（延迟后调用）。
     *
     * @param nodeKey       节点标识
     * @param behavior      行为配置
     * @param callback      事件回调
     * @param inputContext  节点输入上下文，随 NODE_STARTED 事件发布
     * @return 执行结果
     */
    private NodeResult doExecute(String nodeKey, MockBehavior behavior, NodeEventCallback callback,
                                 String inputContext) {
        callback.onStatusChanged(nodeKey, "RUNNING", inputContext);

        int attempt;
        synchronized (behavior) {
            attempt = behavior.getCurrentAttempt();
            behavior.setCurrentAttempt(attempt + 1);
        }

        boolean shouldFail = behavior.isShouldFail()
                && (behavior.getFailAttempts() == 0 || attempt < behavior.getFailAttempts());

        if (shouldFail) {
            log.debug("Mock 节点 {} 第 {} 次执行失败: {}", nodeKey, attempt, behavior.getErrorMsg());
            callback.onLog(nodeKey, "ERROR", behavior.getErrorMsg());
            return NodeResult.failed(behavior.getErrorMsg(), behavior.getDelayMs());
        }

        callback.onOutputChunk(nodeKey, behavior.getOutput());
        callback.onStatusChanged(nodeKey, "SUCCESS");
        return NodeResult.success(behavior.getOutput(),
                DEFAULT_PROMPT_TOKENS, DEFAULT_COMPLETION_TOKENS, DEFAULT_TOTAL_TOKENS,
                behavior.getDelayMs());
    }

    /**
     * 构建默认行为：延迟 100ms，成功，输出 "Mock output for {nodeKey}"。
     *
     * @param nodeKey 节点标识
     * @return 默认 MockBehavior
     */
    private MockBehavior buildDefaultBehavior(String nodeKey) {
        return MockBehavior.builder()
                .delayMs(DEFAULT_DELAY_MS)
                .shouldFail(false)
                .output("Mock output for " + nodeKey)
                .build();
    }

    // ============ MockBehavior 内部类 ============

    /**
     * Mock 行为配置，控制节点的执行行为。
     *
     * <p>使用 {@link #success(String)} 和 {@link #fail(String)} 静态工厂方法快速创建常用配置，
     * 或使用 Builder 自定义全部字段。
     *
     * <p>重试逻辑通过 {@code failAttempts} + {@code currentAttempt} 实现：
     * <ul>
     *   <li>{@code failAttempts=0}：总是失败</li>
     *   <li>{@code failAttempts=1}：第 1 次失败，第 2 次成功</li>
     *   <li>{@code failAttempts=2}：前 2 次失败，第 3 次成功</li>
     * </ul>
     */
    @Data
    @Builder
    public static class MockBehavior {

        /** 执行延迟（毫秒），模拟 LLM 调用耗时，默认 100ms */
        @Builder.Default
        private long delayMs = 100;

        /** 是否失败，默认 false */
        @Builder.Default
        private boolean shouldFail = false;

        /** 失败是否可重试，默认 true */
        @Builder.Default
        private boolean failRetryable = true;

        /** 固定输出文本 */
        private String output;

        /** 失败时的错误信息 */
        private String errorMsg;

        /**
         * 失败几次后成功。
         * <ul>
         *   <li>0 = 总是失败</li>
         *   <li>1 = 第 1 次失败，第 2 次成功</li>
         *   <li>2 = 前 2 次失败，第 3 次成功</li>
         * </ul>
         * 默认 0。
         */
        @Builder.Default
        private int failAttempts = 0;

        /** 当前尝试次数（内部状态，从 0 开始，每次执行递增） */
        @Builder.Default
        private int currentAttempt = 0;

        /**
         * 创建总是成功的行为，使用默认延迟 100ms。
         *
         * @param output 成功时的输出文本
         * @return 配置为成功的 MockBehavior
         */
        public static MockBehavior success(String output) {
            return MockBehavior.builder()
                    .shouldFail(false)
                    .output(output)
                    .build();
        }

        /**
         * 创建总是失败的行为，使用默认延迟 100ms。
         *
         * @param errorMsg 失败时的错误信息
         * @return 配置为失败的 MockBehavior（failAttempts=0，总是失败）
         */
        public static MockBehavior fail(String errorMsg) {
            return MockBehavior.builder()
                    .shouldFail(true)
                    .failAttempts(0)
                    .errorMsg(errorMsg)
                    .build();
        }
    }
}
