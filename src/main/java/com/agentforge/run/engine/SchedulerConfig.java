package com.agentforge.run.engine;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 调度器线程池配置。
 *
 * <p>配置名为 {@code schedulerExecutor} 的 {@link ExecutorService} Bean，
 * 供 {@link Scheduler} 执行分层并发调度使用。
 *
 * <p>线程池参数：
 * <ul>
 *   <li>核心线程数：8（可同时执行 8 个节点）</li>
 *   <li>最大线程数：16（队列满时扩容上限）</li>
 *   <li>空闲存活：60 秒（超过核心数的空闲线程回收时间）</li>
 *   <li>队列容量：100（待执行任务缓冲区）</li>
 *   <li>拒绝策略：CallerRunsPolicy（队列满时由调用线程执行，提供背压）</li>
 *   <li>线程命名：scheduler-N（便于日志排查）</li>
 * </ul>
 *
 * <p>使用自定义 {@link ThreadFactory} 代替 Guava 的 ThreadFactoryBuilder，
 * 设置守护线程标志避免阻止 JVM 退出。
 */
@Configuration
public class SchedulerConfig {

    /**
     * 创建调度器线程池。
     *
     * @return 配置好的 {@link ExecutorService} 实例
     */
    @Bean("schedulerExecutor")
    public ExecutorService schedulerExecutor() {
        return new ThreadPoolExecutor(
                8, 16,
                60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(100),
                new NamedThreadFactory("scheduler"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    /**
     * 自定义线程工厂，创建命名守护线程。
     *
     * <p>线程名称格式为 {@code prefix-N}（如 scheduler-0、scheduler-1），
     * 便于日志排查。所有线程设为守护线程，避免阻止 JVM 退出。
     */
    private static class NamedThreadFactory implements ThreadFactory {

        private final AtomicInteger counter = new AtomicInteger(0);
        private final String prefix;

        /**
         * 构造命名线程工厂。
         *
         * @param prefix 线程名前缀
         */
        NamedThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable r) {
            Thread thread = new Thread(r, prefix + "-" + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        }
    }
}
