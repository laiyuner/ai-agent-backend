package com.agentforge.ws.dto;

/**
 * WebSocket 事件类型枚举（共 11 种）。
 *
 * <p>定义工作流执行过程中所有可能推送给前端的事件类型。
 * 每种事件类型对应一种业务场景，payload 字段结构不同。
 *
 * <p>事件分类：
 * <ul>
 *   <li>工作流级：RUN_STARTED、RUN_FINISHED</li>
 *   <li>节点级：NODE_STARTED、NODE_FINISHED、NODE_FAILED、NODE_RETRYING</li>
 *   <li>流式数据：OUTPUT_CHUNK、TOOL_CALLED、LOG</li>
 *   <li>协议控制：HEARTBEAT_ACK、REPLAY_RESULT</li>
 * </ul>
 */
public enum WebSocketEventType {

    /**
     * 工作流开始执行。
     * <p>payload: runId, workflowName, startedAt
     */
    RUN_STARTED,

    /**
     * 工作流执行完成（成功/失败/终止）。
     * <p>payload: runId, status, finishedAt, duration
     */
    RUN_FINISHED,

    /**
     * 节点开始执行。
     * <p>payload: runId, nodeKey, agentName
     */
    NODE_STARTED,

    /**
     * 节点执行完成。
     * <p>payload: runId, nodeKey, status, output, tokensUsed
     */
    NODE_FINISHED,

    /**
     * 节点执行失败。
     * <p>payload: runId, nodeKey, errorMsg
     */
    NODE_FAILED,

    /**
     * 节点重试。
     * <p>payload: runId, nodeKey, retryCount, reason
     */
    NODE_RETRYING,

    /**
     * LLM 输出分片（流式）。
     * <p>payload: runId, nodeKey, chunk
     */
    OUTPUT_CHUNK,

    /**
     * 工具调用。
     * <p>payload: runId, nodeKey, toolName, args, result
     */
    TOOL_CALLED,

    /**
     * 节点日志。
     * <p>payload: runId, nodeKey, level, message
     */
    LOG,

    /**
     * 心跳响应（服务端响应客户端的 heartbeat）。
     * <p>payload: timestamp
     */
    HEARTBEAT_ACK,

    /**
     * 补发结果（断线重连后服务端告知补发情况）。
     * <p>payload: lastEventSeq, replayedCount, lostEvents
     */
    REPLAY_RESULT,
}
