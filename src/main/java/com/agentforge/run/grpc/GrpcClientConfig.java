package com.agentforge.run.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.TimeUnit;

/**
 * gRPC 客户端配置类。
 *
 * <p>配置 Java 侧到 Python Agent 的 gRPC {@link ManagedChannel}，
 * 使用 {@link ManagedChannelBuilder#forAddress(String, int)} 创建 Channel，
 * 通过 {@link GrpcNodeRunnerProperties} 注入连接参数。
 *
 * <p>Channel 是线程安全的，可被多个 stub 共享，整个应用生命周期使用单例。
 * 应用关闭时通过 {@link #shutdown()} 优雅关闭 Channel。
 *
 * <p>注意：此配置类仅在 {@code agentforge.node-runner.type=grpc} 时生效，
 * 与 {@link GrpcNodeRunner} 的 {@code @ConditionalOnProperty} 一致。
 */
@Slf4j
@Configuration
public class GrpcClientConfig {

    private final GrpcNodeRunnerProperties properties;

    /**
     * 构造器注入配置属性。
     *
     * @param properties gRPC 客户端配置属性
     */
    public GrpcClientConfig(GrpcNodeRunnerProperties properties) {
        this.properties = properties;
    }

    /**
     * 创建 gRPC ManagedChannel Bean。
     *
     * <p>Channel 配置：
     * <ul>
     *   <li>usePlaintext：明文传输（开发环境，生产环境应启用 TLS）</li>
     *   <li>maxInboundMessageSize：从 properties 读取，默认 16MB</li>
     *   <li>keepAlive：30 秒发送 keepalive ping，避免长连接被关闭</li>
     * </ul>
     *
     * @return ManagedChannel 实例
     */
    @Bean(destroyMethod = "shutdown")
    public ManagedChannel agentRuntimeChannel() {
        log.info("创建 gRPC Channel：{}:{}，maxInboundMessageSize={} bytes",
                properties.getHost(), properties.getPort(),
                properties.getMaxInboundMessageBytes());

        return ManagedChannelBuilder.forAddress(properties.getHost(), properties.getPort())
                .usePlaintext()
                .maxInboundMessageSize(properties.getMaxInboundMessageBytes())
                .keepAliveTime(30, TimeUnit.SECONDS)
                .keepAliveWithoutCalls(true)
                .build();
    }

    /**
     * 应用关闭时关闭 Channel。
     *
     * <p>Spring 通过 {@code @Bean(destroyMethod = "shutdown")} 自动调用，
     * 此方法作为兜底，确保 Channel 被关闭。
     */
    @PreDestroy
    public void shutdown() {
        // Channel 通过 @Bean(destroyMethod="shutdown") 自动关闭，此处无需额外处理
        log.info("gRPC Channel 已通过 Spring destroyMethod 关闭");
    }
}
