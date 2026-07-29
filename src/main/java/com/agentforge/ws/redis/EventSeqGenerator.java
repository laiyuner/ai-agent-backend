package com.agentforge.ws.redis;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 事件序列号生成器（基于 Redis INCR）。
 *
 * <p>为每个 runId 维护独立的单调递增序列号，保证分布式环境下多实例部署时序列号全局唯一且单调递增。
 *
 * <p>Redis key 格式：{@code ws:seq:{runId}}
 * <p>序列号从 1 开始，每次调用 INCR 原子递增。
 *
 * <p>注意：序列号 key 不设置 TTL（与 runId 生命周期一致）。
 * 后续可通过定期清理任务删除已完成 runId 的序列号 key（MVP 阶段不处理，Redis 内存占用可忽略）。
 */
@Slf4j
@Component
public class EventSeqGenerator {

    /**
     * 序列号 key 前缀：ws:seq:{runId}。
     */
    private static final String SEQ_KEY_PREFIX = "ws:seq:";

    /**
     * Redis 操作模板（StringRedisTemplate，key/value 都是 String）。
     */
    private final StringRedisTemplate redisTemplate;

    /**
     * 构造器注入 StringRedisTemplate。
     *
     * @param redisTemplate Spring Boot 自动配置的 StringRedisTemplate
     */
    public EventSeqGenerator(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 生成指定 runId 的下一个事件序列号。
     *
     * <p>使用 Redis INCR 命令，保证原子性：
     * <ul>
     *   <li>第一次调用：key 不存在，INCR 创建 key 并设为 1</li>
     *   <li>后续调用：key 已存在，INCR 原子递增</li>
     * </ul>
     *
     * @param runId 工作流执行记录 ID
     * @return 单调递增的序列号（从 1 开始）
     */
    public Long nextSeq(Long runId) {
        String key = SEQ_KEY_PREFIX + runId;
        Long seq = redisTemplate.opsForValue().increment(key);
        if (seq == null) {
            // 理论上 INCR 不会返回 null，但防御性处理
            log.error("Redis INCR 返回 null：key={}", key);
            return System.currentTimeMillis();
        }
        return seq;
    }

    /**
     * 获取指定 runId 的当前序列号（不递增）。
     * <p>用于测试和监控。key 不存在时返回 0。
     *
     * @param runId 工作流执行记录 ID
     * @return 当前序列号；runId 不存在返回 0
     */
    public long currentSeq(Long runId) {
        String key = SEQ_KEY_PREFIX + runId;
        String value = redisTemplate.opsForValue().get(key);
        return value == null ? 0L : Long.parseLong(value);
    }

    /**
     * 清理指定 runId 的序列号 key（用于测试或 runId 完成后清理）。
     *
     * @param runId 工作流执行记录 ID
     */
    public void clearSeq(Long runId) {
        String key = SEQ_KEY_PREFIX + runId;
        redisTemplate.delete(key);
    }
}
