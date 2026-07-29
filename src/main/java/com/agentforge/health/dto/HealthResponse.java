package com.agentforge.health.dto;

import lombok.Data;

import java.util.Map;

/**
 * 健康检查响应体。
 *
 * <p>结构遵循统一规范：
 * <pre>
 * {
 *   "status": "UP" | "DOWN",
 *   "components": {
 *     "database": {"status": "UP", "latencyMs": 5},
 *     "redis":    {"status": "UP"}
 *   },
 *   "version": "1.0.0",
 *   "uptimeSeconds": 3600
 * }
 * </pre>
 *
 * <p>设计说明：
 * <ul>
 *   <li>整体 status 仅当所有组件 UP 时才为 UP，任一 DOWN 即整体 DOWN。</li>
 *   <li>latencyMs 可能为 null（例如 Redis ping 不测量延迟，或组件 DOWN 时无意义）。</li>
 *   <li>version 来自 spring.application.version 或默认 1.0.0。</li>
 * </ul>
 */
@Data
public class HealthResponse {

    /** 整体状态："UP" 或 "DOWN" */
    private String status;

    /** 各组件状态详情 */
    private Map<String, Component> components;

    /** 应用版本号 */
    private String version;

    /** 应用运行时长（秒） */
    private long uptimeSeconds;

    @Data
    public static class Component {

        /** 组件状态："UP" 或 "DOWN" */
        private String status;

        /** 探测延迟（毫秒），可能为 null */
        private Long latencyMs;

        public static Component up(Long latencyMs) {
            Component c = new Component();
            c.status = "UP";
            c.latencyMs = latencyMs;
            return c;
        }

        public static Component down(Long latencyMs) {
            Component c = new Component();
            c.status = "DOWN";
            c.latencyMs = latencyMs;
            return c;
        }
    }

    public static HealthResponse up(Map<String, Component> components, String version, long uptimeSeconds) {
        HealthResponse r = new HealthResponse();
        r.status = "UP";
        r.components = components;
        r.version = version;
        r.uptimeSeconds = uptimeSeconds;
        return r;
    }

    public static HealthResponse down(Map<String, Component> components, String version, long uptimeSeconds) {
        HealthResponse r = new HealthResponse();
        r.status = "DOWN";
        r.components = components;
        r.version = version;
        r.uptimeSeconds = uptimeSeconds;
        return r;
    }
}
