package com.agentforge.ws.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;

/**
 * WebSocket 推送事件基类。
 *
 * <p>所有推送到前端的事件都用此类承载，通过 {@link #eventType} 区分具体类型，
 * {@link #payload} 携带事件特定字段。
 *
 * <p>事件序列号 {@link #eventSeq} 是 runId 维度的单调递增序列号（由 Redis INCR 生成），
 * 前端用于断线重连时补发缺失事件（发送 lastEventSeq，服务端补发 eventSeq > lastEventSeq 的所有事件）。
 *
 * <p>JSON 序列化示例：
 * <pre>{@code
 * {
 *   "eventSeq": 42,
 *   "eventType": "OUTPUT_CHUNK",
 *   "runId": 1001,
 *   "nodeKey": "node_1",
 *   "timestamp": "2026-07-27 15:30:00",
 *   "payload": {
 *     "runId": 1001,
 *     "nodeKey": "node_1",
 *     "chunk": "Hello, "
 *   }
 * }
 * }</pre>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"eventSeq", "eventType", "runId", "nodeKey", "timestamp", "payload"})
public class WebSocketEvent {

    /**
     * 事件序列号（runId 维度单调递增，从 1 开始）。
     * <p>由 Redis INCR 生成，保证分布式环境下全局单调递增。
     * <p>前端断线重连时发送 lastEventSeq，服务端补发 eventSeq > lastEventSeq 的所有事件。
     */
    @JsonProperty("eventSeq")
    private Long eventSeq;

    /**
     * 事件类型（11 种之一）。
     */
    @JsonProperty("eventType")
    private WebSocketEventType eventType;

    /**
     * 工作流执行记录 ID（订阅维度）。
     */
    @JsonProperty("runId")
    private Long runId;

    /**
     * 节点标识（节点级事件有值，工作流级事件为 null）。
     */
    @JsonProperty("nodeKey")
    private String nodeKey;

    /**
     * 事件产生时间（带时区）。
     */
    @JsonProperty("timestamp")
    private OffsetDateTime timestamp;

    /**
     * 事件特定字段（不同 eventType 结构不同）。
     * <p>参见 {@link WebSocketEventType} 枚举中每种事件的 payload 字段说明。
     */
    @JsonProperty("payload")
    private Map<String, Object> payload;

    /**
     * 默认构造器（Jackson 反序列化用）。
     */
    public WebSocketEvent() {
    }

    /**
     * 全参构造器。
     *
     * @param eventSeq  事件序列号
     * @param eventType 事件类型
     * @param runId     工作流执行记录 ID
     * @param nodeKey   节点标识（可 null）
     * @param timestamp 事件时间
     * @param payload   事件 payload
     */
    public WebSocketEvent(Long eventSeq, WebSocketEventType eventType, Long runId,
                           String nodeKey, OffsetDateTime timestamp, Map<String, Object> payload) {
        this.eventSeq = eventSeq;
        this.eventType = eventType;
        this.runId = runId;
        this.nodeKey = nodeKey;
        this.timestamp = timestamp;
        this.payload = payload;
    }

    /**
     * 工厂方法：创建一个新事件。
     *
     * @param eventType 事件类型
     * @param runId     工作流执行记录 ID
     * @param nodeKey   节点标识（工作流级事件传 null）
     * @param payload   事件 payload
     * @return 新事件实例（eventSeq 和 timestamp 由 publisher 填充）
     */
    public static WebSocketEvent of(WebSocketEventType eventType, Long runId,
                                     String nodeKey, Map<String, Object> payload) {
        return new WebSocketEvent(null, eventType, runId, nodeKey, null, payload);
    }

    public Long getEventSeq() {
        return eventSeq;
    }

    public void setEventSeq(Long eventSeq) {
        this.eventSeq = eventSeq;
    }

    public WebSocketEventType getEventType() {
        return eventType;
    }

    public void setEventType(WebSocketEventType eventType) {
        this.eventType = eventType;
    }

    public Long getRunId() {
        return runId;
    }

    public void setRunId(Long runId) {
        this.runId = runId;
    }

    public String getNodeKey() {
        return nodeKey;
    }

    public void setNodeKey(String nodeKey) {
        this.nodeKey = nodeKey;
    }

    public OffsetDateTime getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(OffsetDateTime timestamp) {
        this.timestamp = timestamp;
    }

    public Map<String, Object> getPayload() {
        return payload;
    }

    public void setPayload(Map<String, Object> payload) {
        this.payload = payload;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        WebSocketEvent that = (WebSocketEvent) o;
        return Objects.equals(eventSeq, that.eventSeq)
                && eventType == that.eventType
                && Objects.equals(runId, that.runId)
                && Objects.equals(nodeKey, that.nodeKey)
                && Objects.equals(timestamp, that.timestamp)
                && Objects.equals(payload, that.payload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(eventSeq, eventType, runId, nodeKey, timestamp, payload);
    }

    @Override
    public String toString() {
        return "WebSocketEvent{"
                + "eventSeq=" + eventSeq
                + ", eventType=" + eventType
                + ", runId=" + runId
                + ", nodeKey='" + nodeKey + '\''
                + ", timestamp=" + timestamp
                + ", payload=" + payload
                + '}';
    }
}
