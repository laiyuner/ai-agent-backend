package com.agentforge.run.grpc;

import io.grpc.Status;

/**
 * gRPC 错误分类器。
 *
 * <p>根据 gRPC {@link Status.Code} 判断错误是否可重试，供 {@link GrpcNodeRunner}
 * 在错误处理时决策是否触发上层（Scheduler）的重试逻辑。
 *
 * <p>分类规则：
 * <ul>
 *   <li>可重试：UNAVAILABLE（服务暂时不可用）、DEADLINE_EXCEEDED（超时）、
 *       RESOURCE_EXHAUSTED（资源限流）</li>
 *   <li>不可重试：INVALID_ARGUMENT（参数错误）、NOT_FOUND（资源不存在）、
 *       PERMISSION_DENIED（权限不足）、UNIMPLEMENTED（方法未实现）等</li>
 * </ul>
 */
public final class GrpcExceptionClassifier {

    /** 私有构造器，工具类禁止实例化 */
    private GrpcExceptionClassifier() {
    }

    /**
     * 判断 gRPC 状态码是否对应可重试的错误。
     *
     * <p>可重试的场景：
     * <ul>
     *   <li>{@link Status.Code#UNAVAILABLE}：服务暂时不可用（网络抖动、服务重启）</li>
     *   <li>{@link Status.Code#DEADLINE_EXCEEDED}：调用超时（LLM 响应慢）</li>
     *   <li>{@link Status.Code#RESOURCE_EXHAUSTED}：资源耗尽（限流、连接池满）</li>
     * </ul>
     *
     * @param code gRPC 状态码
     * @return true 表示可重试，false 表示不可重试
     */
    public static boolean isRetryable(Status.Code code) {
        if (code == null) {
            // 未知错误默认不可重试
            return false;
        }
        return switch (code) {
            case UNAVAILABLE, DEADLINE_EXCEEDED, RESOURCE_EXHAUSTED -> true;
            default -> false;
        };
    }

    /**
     * 从异常对象提取 gRPC 状态码。
     *
     * @param throwable 异常对象
     * @return gRPC 状态码，非 gRPC 异常返回 null
     */
    public static Status.Code extractCode(Throwable throwable) {
        if (throwable == null) {
            return null;
        }
        Status status = Status.fromThrowable(throwable);
        return status != null ? status.getCode() : null;
    }
}
