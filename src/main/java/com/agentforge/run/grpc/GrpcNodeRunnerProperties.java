package com.agentforge.run.grpc;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * gRPC NodeRunner 配置属性类。
 *
 * <p>对应 application.yml 中 {@code agentforge.grpc} 配置段，用于配置
 * Java 侧 gRPC 客户端连接 Python Agent 服务的参数。
 *
 * <p>配置示例：
 * <pre>{@code
 * agentforge:
 *   grpc:
 *     host: 127.0.0.1
 *     port: 50051
 *     deadline-ms: 60000
 *     max-inbound-message-bytes: 16777216
 * }</pre>
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "agentforge.grpc")
public class GrpcNodeRunnerProperties {

    /** Python Agent gRPC 服务地址，默认 127.0.0.1（本地部署） */
    private String host = "127.0.0.1";

    /** Python Agent gRPC 服务端口，默认 50051 */
    private int port = 50051;

    /** gRPC 调用超时时间（毫秒），默认 60000（60 秒），覆盖单个 LLM 调用 + 工具调用的总耗时 */
    private long deadlineMs = 60_000L;

    /** gRPC 最大入站消息字节数，默认 16MB（流式响应可能累积较大） */
    private int maxInboundMessageBytes = 16 * 1024 * 1024;
}
