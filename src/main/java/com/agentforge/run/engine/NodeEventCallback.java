package com.agentforge.run.engine;

/**
 * 节点执行事件回调接口。
 *
 * <p>由工作流引擎实现，在 {@link NodeRunner#execute} 执行过程中被回调，
 * 用于实时推送节点执行事件到前端（通过 WebSocket / SSE）或记录日志。
 *
 * <p>所有回调方法都是同步调用的，实现方应避免耗时操作，以免阻塞节点执行。
 *
 * <p>不需要回调的场景可使用 {@link NoOpNodeEventCallback#INSTANCE}。
 */
public interface NodeEventCallback {

    /**
     * 输出分片回调，LLM 流式输出时每个 chunk 触发一次。
     *
     * @param nodeKey 节点标识
     * @param chunk   输出文本分片
     */
    void onOutputChunk(String nodeKey, String chunk);

    /**
     * 工具调用回调，Agent 调用 MCP 工具时触发。
     *
     * @param nodeKey  节点标识
     * @param toolName 工具名称
     * @param args     工具入参（JSON 字符串）
     * @param result   工具返回结果（JSON 字符串）
     */
    void onToolCalled(String nodeKey, String toolName, String args, String result);

    /**
     * 状态变更回调，节点执行状态流转时触发。
     *
     * @param nodeKey 节点标识
     * @param status  新状态：PENDING / RUNNING / SUCCESS / FAILED / RETRYING 等
     */
    void onStatusChanged(String nodeKey, String status);

    /**
     * 状态变更回调（带节点输入上下文），节点进入 RUNNING 时用于发布 NODE_STARTED 事件。
     *
     * <p>默认实现忽略 {@code inputContext}，委托给 {@link #onStatusChanged(String, String)}，
     * 因此不需要输入上下文的场景（如 {@link NoOpNodeEventCallback}、测试桩）无需实现此方法。
     *
     * @param nodeKey       节点标识
     * @param status        新状态：PENDING / RUNNING / SUCCESS / FAILED / RETRYING 等
     * @param inputContext  节点输入上下文（RUNNING 时为节点实际输入；其他状态可为 null）
     */
    default void onStatusChanged(String nodeKey, String status, String inputContext) {
        onStatusChanged(nodeKey, status);
    }

    /**
     * 日志回调，记录执行过程中的信息日志。
     *
     * @param nodeKey 节点标识
     * @param level   日志级别：INFO / WARN / ERROR / DEBUG
     * @param message 日志消息
     */
    void onLog(String nodeKey, String level, String message);

    /**
     * 重试回调，节点执行失败后触发重试时调用。
     *
     * @param nodeKey    节点标识
     * @param retryCount 当前重试次数（从 1 开始）
     * @param reason     重试原因（上次失败的错误信息）
     */
    void onRetrying(String nodeKey, int retryCount, String reason);

    /**
     * 空实现的 {@link NodeEventCallback}，所有方法均为空操作。
     *
     * <p>用于不需要事件回调的场景，如单元测试或静默执行。
     * 使用单例 {@link #INSTANCE} 避免重复创建。
     */
    NoOpNodeEventCallback INSTANCE = new NoOpNodeEventCallback();

    /**
     * 空实现的回调适配器。
     */
    class NoOpNodeEventCallback implements NodeEventCallback {
        @Override
        public void onOutputChunk(String nodeKey, String chunk) { }

        @Override
        public void onToolCalled(String nodeKey, String toolName, String args, String result) { }

        @Override
        public void onStatusChanged(String nodeKey, String status) { }

        @Override
        public void onLog(String nodeKey, String level, String message) { }

        @Override
        public void onRetrying(String nodeKey, int retryCount, String reason) { }
    }
}
