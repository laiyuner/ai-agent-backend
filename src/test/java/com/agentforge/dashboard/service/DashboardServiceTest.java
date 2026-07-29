package com.agentforge.dashboard.service;

import com.agentforge.dashboard.dto.DashboardStats;
import com.agentforge.dashboard.mapper.DashboardMapper;
import com.agentforge.security.PermissionChecker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * DashboardService 单元测试。
 *
 * <p>覆盖场景：
 * <ul>
 *   <li>ADMIN 用户：传 null ownerId/userId，查全平台数据</li>
 *   <li>DEVELOPER 用户：传当前用户 ID，查自己的数据</li>
 *   <li>除零保护：无执行记录时成功率返回 0.0</li>
 *   <li>null 防御：avgDuration/sumTokens 返回 null 时转为 0</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DashboardService 单元测试")
class DashboardServiceTest {

    @Mock
    private DashboardMapper dashboardMapper;

    @Mock
    private PermissionChecker permissionChecker;

    @InjectMocks
    private DashboardService dashboardService;

    @Test
    @DisplayName("getStats（ADMIN）：传 null ownerId/userId，查全平台数据")
    void getStats_admin_shouldQueryAllData() {
        // given
        when(permissionChecker.isAdmin()).thenReturn(true);
        // ADMIN 时 ownerId/userId 为 null
        when(dashboardMapper.countWorkflows(null)).thenReturn(15L);
        when(dashboardMapper.countAgents(null)).thenReturn(8L);
        when(dashboardMapper.countRunsToday(null)).thenReturn(23L);
        when(dashboardMapper.countSuccessfulRunsToday(null)).thenReturn(21L);
        when(dashboardMapper.avgDurationToday(null)).thenReturn(180000L);
        when(dashboardMapper.sumTokensToday(null)).thenReturn(150000L);

        // when
        DashboardStats stats = dashboardService.getStats();

        // then
        assertEquals(15L, stats.getWorkflowCount());
        assertEquals(8L, stats.getAgentCount());
        assertEquals(23L, stats.getRunCountToday());
        assertEquals(21.0 / 23.0, stats.getSuccessRate(), 0.001);
        assertEquals(180000L, stats.getAvgDurationMs());
        assertEquals(150000L, stats.getTokenUsageToday());
        verify(dashboardMapper, times(1)).countWorkflows(null);
        verify(dashboardMapper, times(1)).countRunsToday(null);
    }

    @Test
    @DisplayName("getStats（DEVELOPER）：传当前用户 ID，查自己的数据")
    void getStats_developer_shouldQueryOwnData() {
        // given
        Long userId = 2L;
        when(permissionChecker.isAdmin()).thenReturn(false);
        when(permissionChecker.getCurrentUserId()).thenReturn(userId);
        when(dashboardMapper.countWorkflows(userId)).thenReturn(5L);
        when(dashboardMapper.countAgents(userId)).thenReturn(3L);
        when(dashboardMapper.countRunsToday(userId)).thenReturn(10L);
        when(dashboardMapper.countSuccessfulRunsToday(userId)).thenReturn(8L);
        when(dashboardMapper.avgDurationToday(userId)).thenReturn(120000L);
        when(dashboardMapper.sumTokensToday(userId)).thenReturn(50000L);

        // when
        DashboardStats stats = dashboardService.getStats();

        // then
        assertEquals(5L, stats.getWorkflowCount());
        assertEquals(3L, stats.getAgentCount());
        assertEquals(10L, stats.getRunCountToday());
        assertEquals(0.8, stats.getSuccessRate(), 0.001);
        assertEquals(120000L, stats.getAvgDurationMs());
        assertEquals(50000L, stats.getTokenUsageToday());
        verify(dashboardMapper, times(1)).countWorkflows(userId);
        verify(dashboardMapper, times(1)).countRunsToday(userId);
    }

    @Test
    @DisplayName("getStats：无执行记录时成功率返回 0.0（除零保护）")
    void getStats_noRuns_successRateShouldBeZero() {
        // given
        when(permissionChecker.isAdmin()).thenReturn(true);
        when(dashboardMapper.countWorkflows(null)).thenReturn(0L);
        when(dashboardMapper.countAgents(null)).thenReturn(0L);
        when(dashboardMapper.countRunsToday(null)).thenReturn(0L);
        when(dashboardMapper.countSuccessfulRunsToday(null)).thenReturn(0L);
        when(dashboardMapper.avgDurationToday(null)).thenReturn(null);
        when(dashboardMapper.sumTokensToday(null)).thenReturn(null);

        // when
        DashboardStats stats = dashboardService.getStats();

        // then
        assertEquals(0L, stats.getRunCountToday());
        assertEquals(0.0, stats.getSuccessRate());
        assertEquals(0L, stats.getAvgDurationMs());
        assertEquals(0L, stats.getTokenUsageToday());
    }

    @Test
    @DisplayName("getStats：avgDuration 返回 null 时转为 0")
    void getStats_nullAvgDuration_shouldReturnZero() {
        // given
        when(permissionChecker.isAdmin()).thenReturn(true);
        when(dashboardMapper.countWorkflows(null)).thenReturn(1L);
        when(dashboardMapper.countAgents(null)).thenReturn(1L);
        when(dashboardMapper.countRunsToday(null)).thenReturn(5L);
        when(dashboardMapper.countSuccessfulRunsToday(null)).thenReturn(5L);
        when(dashboardMapper.avgDurationToday(null)).thenReturn(null);
        when(dashboardMapper.sumTokensToday(null)).thenReturn(100L);

        // when
        DashboardStats stats = dashboardService.getStats();

        // then
        assertEquals(0L, stats.getAvgDurationMs());
        assertEquals(100L, stats.getTokenUsageToday());
    }

    @Test
    @DisplayName("getStats：全部成功时成功率为 1.0")
    void getStats_allSuccessful_successRateShouldBeOne() {
        // given
        when(permissionChecker.isAdmin()).thenReturn(true);
        when(dashboardMapper.countWorkflows(null)).thenReturn(0L);
        when(dashboardMapper.countAgents(null)).thenReturn(0L);
        when(dashboardMapper.countRunsToday(null)).thenReturn(10L);
        when(dashboardMapper.countSuccessfulRunsToday(null)).thenReturn(10L);
        when(dashboardMapper.avgDurationToday(null)).thenReturn(5000L);
        when(dashboardMapper.sumTokensToday(null)).thenReturn(1000L);

        // when
        DashboardStats stats = dashboardService.getStats();

        // then
        assertEquals(1.0, stats.getSuccessRate(), 0.001);
    }
}
