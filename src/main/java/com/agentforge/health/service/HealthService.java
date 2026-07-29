package com.agentforge.health.service;

import com.agentforge.health.dto.HealthResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 健康检查服务，聚合各基础设施组件的存活探测。
 *
 * <p>当前检查项：
 * <ul>
 *   <li>database：执行 SELECT 1，测量延迟</li>
 *   <li>redis：发送 PING 命令</li>
 * </ul>
 *
 * <p>整体状态规则：所有组件 UP 才为 UP，任一 DOWN 即整体 DOWN。
 *
 * <p>设计说明：
 * <ul>
 *   <li>异常被捕获并转为 DOWN 状态，避免健康检查本身抛异常导致接口返回 500。</li>
 *   <li>使用 LinkedHashMap 保持 components 的插入顺序（database 在前），便于前端稳定展示。</li>
 *   <li>startTime 在 Bean 初始化时记录，反映 JVM 内应用运行时长（非 OS 启动时间）。</li>
 *   <li>未来扩展（如 RabbitMQ、磁盘空间等）只需新增 checkXxx 方法并加入 components 即可。</li>
 * </ul>
 */
@Service
public class HealthService {

    /** 日志记录器 */
    private static final Logger log = LoggerFactory.getLogger(HealthService.class);

    /** JDBC 模板，用于数据库存活探测 */
    private final JdbcTemplate jdbcTemplate;
    /** Redis 连接工厂，用于 Redis 存活探测 */
    private final RedisConnectionFactory redisConnectionFactory;
    /** 应用版本号，来自配置 spring.application.version，默认 1.0.0 */
    private final String version;
    /** Bean 初始化时间，用于计算应用运行时长（uptime） */
    private final Instant startTime;

    /**
     * 构造健康检查服务，由 Spring 注入依赖。
     *
     * @param jdbcTemplate JDBC 模板
     * @param redisConnectionFactory Redis 连接工厂
     * @param version 应用版本号（来自配置，缺省为 1.0.0）
     */
    public HealthService(JdbcTemplate jdbcTemplate,
                         RedisConnectionFactory redisConnectionFactory,
                         @Value("${spring.application.version:1.0.0}") String version) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisConnectionFactory = redisConnectionFactory;
        this.version = version;
        this.startTime = Instant.now();
    }

    /**
     * 执行健康检查，聚合 database 和 redis 两个组件的探测结果。
     *
     * <p>整体状态规则：所有组件 UP 才为 UP，任一 DOWN 即整体 DOWN。
     *
     * @return 健康检查响应，包含各组件状态、应用版本和运行时长
     */
    public HealthResponse check() {
        // LinkedHashMap 保证 components 输出顺序稳定，便于前端展示与日志比对
        Map<String, HealthResponse.Component> components = new LinkedHashMap<>();

        components.put("database", checkDatabase());
        components.put("redis", checkRedis());

        boolean allUp = components.values().stream()
                .allMatch(c -> "UP".equals(c.getStatus()));

        long uptime = Instant.now().getEpochSecond() - startTime.getEpochSecond();
        return allUp
                ? HealthResponse.up(components, version, uptime)
                : HealthResponse.down(components, version, uptime);
    }

    /**
     * 数据库存活探测：执行 SELECT 1。
     * 失败任何异常（连接拒绝、超时、权限等）都视为 DOWN。
     */
    private HealthResponse.Component checkDatabase() {
        long start = System.currentTimeMillis();
        try {
            jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            long latency = System.currentTimeMillis() - start;
            return HealthResponse.Component.up(latency);
        } catch (Exception e) {
            log.warn("健康检查：数据库不可用 - {}", e.getMessage());
            return HealthResponse.Component.down(null);
        }
    }

    /**
     * Redis 存活探测：发送 PING 命令。
     * 不测量延迟（单次 PING 太快，延迟值意义不大）。
     */
    private HealthResponse.Component checkRedis() {
        try {
            redisConnectionFactory.getConnection().ping();
            return HealthResponse.Component.up(null);
        } catch (Exception e) {
            log.warn("健康检查：Redis 不可用 - {}", e.getMessage());
            return HealthResponse.Component.down(null);
        }
    }
}
