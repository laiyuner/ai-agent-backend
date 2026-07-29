package com.agentforge.health.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.health.dto.HealthResponse;
import com.agentforge.health.service.HealthService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HealthControllerTest {

    @Mock
    private HealthService healthService;

    @InjectMocks
    private HealthController healthController;

    @Test
    void health_allUp_shouldReturnUpStatus() {
        HealthResponse expected = HealthResponse.up(
                Map.of(
                        "database", HealthResponse.Component.up(5L),
                        "redis", HealthResponse.Component.up(null)
                ),
                "1.0.0", 3600L);
        when(healthService.check()).thenReturn(expected);

        ApiResponse<HealthResponse> result = healthController.health();

        assertEquals(0, result.getCode());
        HealthResponse data = result.getData();
        assertEquals("UP", data.getStatus());
        assertNotNull(data.getComponents().get("database"));
        assertEquals(5L, data.getComponents().get("database").getLatencyMs());
    }

    @Test
    void health_databaseDown_shouldReturnDownStatus() {
        HealthResponse expected = HealthResponse.down(
                Map.of("database", HealthResponse.Component.down(null)),
                "1.0.0", 3600L);
        when(healthService.check()).thenReturn(expected);

        ApiResponse<HealthResponse> result = healthController.health();

        // 即使整体 DOWN，HTTP 层仍返回 200 + code=0（请求成功，业务状态在 data.status 中）
        assertEquals(0, result.getCode());
        assertEquals("DOWN", result.getData().getStatus());
    }

    @Test
    void health_partialDown_shouldReturnDownStatus() {
        // 数据库 UP 但 Redis DOWN，整体应为 DOWN
        HealthResponse expected = HealthResponse.down(
                Map.of(
                        "database", HealthResponse.Component.up(5L),
                        "redis", HealthResponse.Component.down(null)
                ),
                "1.0.0", 3600L);
        when(healthService.check()).thenReturn(expected);

        ApiResponse<HealthResponse> result = healthController.health();

        HealthResponse data = result.getData();
        assertEquals("DOWN", data.getStatus());
        assertEquals("UP", data.getComponents().get("database").getStatus());
        assertEquals("DOWN", data.getComponents().get("redis").getStatus());
    }
}
