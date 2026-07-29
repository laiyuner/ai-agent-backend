package com.agentforge.ws.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * WebSocket 客户端消息（前端 → 服务端）。
 *
 * <p>前端通过 WebSocket 连接发送的消息，用于订阅/取消订阅 runId、心跳、断线重连补发。
 *
 * <p>消息类型：
 * <ul>
 *   <li>{@code subscribe}：订阅新的 runId（切换订阅，先取消旧的再订阅新的）</li>
 *   <li>{@code unsubscribe}：取消当前订阅</li>
 *   <li>{@code heartbeat}：心跳，服务端响应 HEARTBEAT_ACK</li>
 *   <li>{@code replay}：断线重连补发，服务端根据 lastEventSeq 补发缺失事件</li>
 * </ul>
 *
 * <p>JSON 序列化示例：
 * <pre>{@code
 * // 订阅
 * {"type": "subscribe", "runId": 1001}
 *
 * // 心跳
 * {"type": "heartbeat"}
 *
 * // 补发
 * {"type": "replay", "runId": 1001, "lastEventSeq": 50}
 * }</pre>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class WebSocketClientMessage {

    /**
     * 消息类型：subscribe / unsubscribe / heartbeat / replay。
     */
    @JsonProperty("type")
    private String type;

    /**
     * 工作流执行记录 ID（subscribe/replay 时必填）。
     */
    @JsonProperty("runId")
    private Long runId;

    /**
     * 最后收到的事件序列号（仅 replay 时必填）。
     * <p>服务端补发 eventSeq > lastEventSeq 的所有事件。
     */
    @JsonProperty("lastEventSeq")
    private Long lastEventSeq;

    /**
     * 默认构造器（Jackson 反序列化用）。
     */
    public WebSocketClientMessage() {
    }

    /**
     * 全参构造器。
     */
    public WebSocketClientMessage(String type, Long runId, Long lastEventSeq) {
        this.type = type;
        this.runId = runId;
        this.lastEventSeq = lastEventSeq;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Long getRunId() {
        return runId;
    }

    public void setRunId(Long runId) {
        this.runId = runId;
    }

    public Long getLastEventSeq() {
        return lastEventSeq;
    }

    public void setLastEventSeq(Long lastEventSeq) {
        this.lastEventSeq = lastEventSeq;
    }

    @Override
    public String toString() {
        return "WebSocketClientMessage{"
                + "type='" + type + '\''
                + ", runId=" + runId
                + ", lastEventSeq=" + lastEventSeq
                + '}';
    }
}
