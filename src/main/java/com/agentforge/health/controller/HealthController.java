package com.agentforge.health.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.health.dto.HealthResponse;
import com.agentforge.health.service.HealthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 健康检查 API。
 *
 * <p>端点：GET /api/v1/health
 *
 * <p>访问控制：在 SecurityConfig 中配置为 permitAll，无需认证即可访问。
 * 同时在 RateLimitFilter 中跳过限流，确保监控探针永远可达。
 *
 * <p>响应：统一封装在 {@link ApiResponse} 中，code=0 表示请求成功，
 * data.status 才是真正的健康状态（UP/DOWN）。
 *
 * <p>注意与 Spring Boot Actuator 的 /actuator/health 区分：
 * <ul>
 *   <li>/api/v1/health：业务层健康检查，包含 database + redis，对外暴露</li>
 *   <li>/actuator/health：框架级健康检查，默认仅在内网/运维侧暴露</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    /** 健康检查服务，聚合各基础设施组件的存活探测 */
    private final HealthService healthService;

    /**
     * 构造健康检查控制器，由 Spring 注入 {@link HealthService}。
     *
     * @param healthService 健康检查服务
     */
    public HealthController(HealthService healthService) {
        this.healthService = healthService;
    }

    /**
     * 健康检查端点：GET /api/v1/health。
     *
     * <p>无需认证（在 SecurityConfig 中配置为 permitAll），用于监控探针探测服务存活状态。
     *
     * @return 统一响应封装的健康检查结果，data.status 为 UP/DOWN
     */
    @GetMapping
    public ApiResponse<HealthResponse> health() {
        return ApiResponse.success(healthService.check());
    }
}
