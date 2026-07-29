package com.agentforge.run.engine;

/**
 * 节点执行重试策略。
 *
 * <p>控制失败节点的重试行为，包括最大重试次数、退避延迟和可重试性判断。
 * 由 {@link Scheduler} 在节点执行失败时使用。
 *
 * <p>退避策略：指数退避，第 N 次重试的延迟为 {@code backoffMs * 2^N}，
 * 例如 backoffMs=1000 时延迟序列为 1s、2s、4s。
 *
 * <p>可重试性判断：错误信息中包含 "invalid"、"forbidden" 或 "unauthorized"
 * 时视为不可重试（参数错误、权限不足），其他错误（超时、网络错误）可重试。
 */
public class RetryPolicy {

    /** 最大重试次数 */
    private final int maxRetry;

    /** 基础退避延迟（毫秒） */
    private final long backoffMs;

    /**
     * 构造重试策略。
     *
     * @param maxRetry 最大重试次数（0 表示不重试）
     * @param backoffMs 基础退避延迟（毫秒），实际延迟按指数增长
     */
    public RetryPolicy(int maxRetry, long backoffMs) {
        this.maxRetry = maxRetry;
        this.backoffMs = backoffMs;
    }

    /**
     * 计算第 retryCount 次重试的退避延迟。
     *
     * <p>指数退避：{@code backoffMs * 2^retryCount}。
     * 例如 backoffMs=1000 时：第 0 次=1s，第 1 次=2s，第 2 次=4s。
     *
     * @param retryCount 重试次数（从 0 开始）
     * @return 退避延迟（毫秒）
     */
    public long getNextRetryDelay(int retryCount) {
        return backoffMs * (1L << retryCount);
    }

    /**
     * 判断错误是否可重试。
     *
     * <p>不可重试的错误（参数错误、权限不足）：
     * <ul>
     *   <li>错误信息包含 "invalid"（参数无效）</li>
     *   <li>错误信息包含 "forbidden"（禁止访问）</li>
     *   <li>错误信息包含 "unauthorized"（未授权）</li>
     * </ul>
     * 其他错误（超时、网络错误）可重试。
     *
     * @param errorMsg 错误信息，为 null 时视为可重试
     * @return true 表示可重试
     */
    public boolean isRetryable(String errorMsg) {
        if (errorMsg == null || errorMsg.isEmpty()) {
            return true;
        }
        String lower = errorMsg.toLowerCase();
        return !lower.contains("invalid")
                && !lower.contains("forbidden")
                && !lower.contains("unauthorized");
    }

    /**
     * 判断是否还可以重试。
     *
     * @param currentRetryCount 当前已重试次数
     * @return true 表示还可以重试
     */
    public boolean canRetry(int currentRetryCount) {
        return currentRetryCount < maxRetry;
    }

    /**
     * 获取最大重试次数。
     *
     * @return 最大重试次数
     */
    public int getMaxRetry() {
        return maxRetry;
    }

    /**
     * 获取基础退避延迟。
     *
     * @return 基础退避延迟（毫秒）
     */
    public long getBackoffMs() {
        return backoffMs;
    }
}
