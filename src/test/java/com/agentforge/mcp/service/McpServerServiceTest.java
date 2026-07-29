package com.agentforge.mcp.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.common.PageResult;
import com.agentforge.mcp.dto.CreateMcpServerRequest;
import com.agentforge.mcp.dto.McpConnectionTestResult;
import com.agentforge.mcp.dto.McpServerResponse;
import com.agentforge.mcp.dto.UpdateMcpServerRequest;
import com.agentforge.mcp.entity.McpServer;
import com.agentforge.mcp.mapper.McpServerMapper;
import com.agentforge.security.LoginUser;
import com.agentforge.security.PermissionChecker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * McpServerService 单元测试，使用 Mockito 模拟 Mapper 层，使用真实 PermissionChecker。
 *
 * <p>测试维度：
 * <ul>
 *   <li>list()：分页查询，ADMIN 可见全部，DEVELOPER 仅可见自己的</li>
 *   <li>getById()：资源存在和不存在</li>
 *   <li>create()：stdio/sse 传输类型校验，owner_id 注入</li>
 *   <li>update()：所有权校验、传输类型变更校验、PATCH 语义</li>
 *   <li>delete()：所有权校验、Agent 引用检查</li>
 *   <li>testConnection() / getTools()：Phase 2 骨架响应</li>
 * </ul>
 *
 * <p>PermissionChecker 使用真实实例（不 mock），通过 SecurityContextHolder 设置登录用户，
 * 保证权限校验逻辑被真实测试。
 */
@ExtendWith(MockitoExtension.class)
class McpServerServiceTest {

    @Mock
    private McpServerMapper mcpServerMapper;

    private PermissionChecker permissionChecker;
    private McpServerService mcpServerService;

    @BeforeEach
    void setUp() {
        permissionChecker = new PermissionChecker();
        mcpServerService = new McpServerService(mcpServerMapper, permissionChecker);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ============ list() 测试 ============

    @Test
    @DisplayName("list() ADMIN 可见全部，忽略 owner_id 过滤")
    void list_admin_shouldSeeAll() {
        loginAsAdmin();
        when(mcpServerMapper.findByPage(eq(0), eq(10), isNull(), eq(1L), eq(true)))
                .thenReturn(List.of(buildServer(1L, "server1", 1L), buildServer(2L, "server2", 2L)));
        when(mcpServerMapper.count(isNull(), eq(1L), eq(true))).thenReturn(2L);

        PageResult<McpServerResponse> result = mcpServerService.list(1, 10, null);

        assertEquals(2, result.getItems().size());
        assertEquals(2L, result.getTotal());
        verify(mcpServerMapper).findByPage(0, 10, null, 1L, true);
    }

    @Test
    @DisplayName("list() DEVELOPER 仅可见自己的（mcp_server 表无 is_public 列）")
    void list_developer_shouldSeeOnlyOwn() {
        loginAsDeveloper(2L);
        when(mcpServerMapper.findByPage(eq(0), eq(10), isNull(), eq(2L), eq(false)))
                .thenReturn(List.of(buildServer(3L, "my-server", 2L)));
        when(mcpServerMapper.count(isNull(), eq(2L), eq(false))).thenReturn(1L);

        PageResult<McpServerResponse> result = mcpServerService.list(1, 10, null);

        assertEquals(1, result.getItems().size());
        assertEquals("my-server", result.getItems().get(0).getName());
        verify(mcpServerMapper).findByPage(0, 10, null, 2L, false);
    }

    @Test
    @DisplayName("list() 带关键词查询应传递 keyword 参数")
    void list_withKeyword_shouldPassKeyword() {
        loginAsAdmin();
        when(mcpServerMapper.findByPage(eq(0), eq(10), eq("brave"), eq(1L), eq(true)))
                .thenReturn(List.of());
        when(mcpServerMapper.count(eq("brave"), eq(1L), eq(true))).thenReturn(0L);

        PageResult<McpServerResponse> result = mcpServerService.list(1, 10, "brave");

        assertTrue(result.getItems().isEmpty());
        verify(mcpServerMapper).findByPage(0, 10, "brave", 1L, true);
    }

    // ============ getById() 测试 ============

    @Test
    @DisplayName("getById() 资源存在应返回详情")
    void getById_existing_shouldReturnResponse() {
        loginAsAdmin();
        McpServer server = buildServer(1L, "test-server", 1L);
        when(mcpServerMapper.findById(1L)).thenReturn(server);

        McpServerResponse response = mcpServerService.getById(1L);

        assertEquals(1L, response.getId());
        assertEquals("test-server", response.getName());
        assertEquals("stdio", response.getTransportType());
    }

    @Test
    @DisplayName("getById() 资源不存在应抛出 MCP_SERVER_NOT_FOUND")
    void getById_notFound_shouldThrow() {
        loginAsAdmin();
        when(mcpServerMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.getById(999L));
        assertEquals(ErrorCode.MCP_SERVER_NOT_FOUND, ex.getErrorCode());
    }

    // ============ create() 测试 ============

    @Test
    @DisplayName("create() stdio 传输类型，提供 command 应创建成功")
    void create_stdioTransport_shouldSucceed() {
        loginAsDeveloper(2L);
        CreateMcpServerRequest request = new CreateMcpServerRequest();
        request.setName("brave-search");
        request.setDescription("Brave Search MCP");
        request.setTransportType("stdio");
        request.setCommand("npx");
        request.setArgs(List.of("-y", "@mcp/server-brave-search"));
        request.setEnvVars(Map.of("API_KEY", "xxx"));

        when(mcpServerMapper.insert(any(McpServer.class))).thenAnswer(invocation -> {
            McpServer s = invocation.getArgument(0);
            s.setId(10L);
            return 1;
        });

        McpServerResponse response = mcpServerService.create(request);

        assertEquals(10L, response.getId());
        assertEquals("brave-search", response.getName());
        assertEquals("stdio", response.getTransportType());
        assertEquals("npx", response.getCommand());
        assertEquals(List.of("-y", "@mcp/server-brave-search"), response.getArgs());
        assertEquals(Map.of("API_KEY", "xxx"), response.getEnvVars());
        assertTrue(response.getEnabled(), "enabled 未指定时应默认为 true");
        verify(mcpServerMapper).insert(argThat(s ->
                s.getOwnerId().equals(2L)
                        && s.getName().equals("brave-search")
                        && Boolean.TRUE.equals(s.getEnabled())));
    }

    @Test
    @DisplayName("create() sse 传输类型，提供 url 应创建成功")
    void create_sseTransport_shouldSucceed() {
        loginAsDeveloper(2L);
        CreateMcpServerRequest request = new CreateMcpServerRequest();
        request.setName("remote-mcp");
        request.setTransportType("sse");
        request.setUrl("https://example.com/mcp/sse");

        when(mcpServerMapper.insert(any(McpServer.class))).thenAnswer(invocation -> {
            McpServer s = invocation.getArgument(0);
            s.setId(11L);
            return 1;
        });

        McpServerResponse response = mcpServerService.create(request);

        assertEquals(11L, response.getId());
        assertEquals("sse", response.getTransportType());
        assertEquals("https://example.com/mcp/sse", response.getUrl());
    }

    @Test
    @DisplayName("create() stdio 传输类型未提供 command 应抛出 PARAM_INVALID")
    void create_stdioWithoutCommand_shouldThrow() {
        loginAsDeveloper(2L);
        CreateMcpServerRequest request = new CreateMcpServerRequest();
        request.setName("bad-server");
        request.setTransportType("stdio");
        // command 为 null

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.create(request));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("command"));
        verify(mcpServerMapper, never()).insert(any());
    }

    @Test
    @DisplayName("create() sse 传输类型未提供 url 应抛出 PARAM_INVALID")
    void create_sseWithoutUrl_shouldThrow() {
        loginAsDeveloper(2L);
        CreateMcpServerRequest request = new CreateMcpServerRequest();
        request.setName("bad-server");
        request.setTransportType("sse");
        // url 为 null

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.create(request));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("url"));
        verify(mcpServerMapper, never()).insert(any());
    }

    @Test
    @DisplayName("create() 未知传输类型应抛出 PARAM_INVALID")
    void create_unknownTransport_shouldThrow() {
        loginAsDeveloper(2L);
        CreateMcpServerRequest request = new CreateMcpServerRequest();
        request.setName("bad-server");
        request.setTransportType("websocket");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.create(request));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
        verify(mcpServerMapper, never()).insert(any());
    }

    @Test
    @DisplayName("create() enabled 显式为 false 应保留 false")
    void create_enabledFalse_shouldKeepFalse() {
        loginAsDeveloper(2L);
        CreateMcpServerRequest request = new CreateMcpServerRequest();
        request.setName("disabled-server");
        request.setTransportType("stdio");
        request.setCommand("python");
        request.setEnabled(false);

        when(mcpServerMapper.insert(any(McpServer.class))).thenAnswer(invocation -> {
            McpServer s = invocation.getArgument(0);
            s.setId(12L);
            return 1;
        });

        mcpServerService.create(request);

        verify(mcpServerMapper).insert(argThat(s -> Boolean.FALSE.equals(s.getEnabled())));
    }

    // ============ update() 测试 ============

    @Test
    @DisplayName("update() 资源不存在应抛出 MCP_SERVER_NOT_FOUND")
    void update_notFound_shouldThrow() {
        loginAsAdmin();
        when(mcpServerMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.update(999L, new UpdateMcpServerRequest()));
        assertEquals(ErrorCode.MCP_SERVER_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("update() 非 owner 且非 ADMIN 应抛出 AccessDeniedException")
    void update_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        McpServer existing = buildServer(1L, "server", 3L); // owner 是 3L
        when(mcpServerMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class,
                () -> mcpServerService.update(1L, new UpdateMcpServerRequest()));
    }

    @Test
    @DisplayName("update() ADMIN 可更新他人资源")
    void update_admin_canUpdateOthers() {
        loginAsAdmin();
        McpServer existing = buildServer(1L, "server", 3L); // owner 是 3L
        when(mcpServerMapper.findById(1L)).thenReturn(existing);
        when(mcpServerMapper.findById(1L)).thenReturn(existing, existing);

        UpdateMcpServerRequest request = new UpdateMcpServerRequest();
        request.setName("updated-by-admin");

        // 这里需要 mock 两次 findById：第一次是 update 内部查找，第二次是返回更新后的结果
        McpServer updated = buildServer(1L, "updated-by-admin", 3L);
        when(mcpServerMapper.findById(1L)).thenReturn(existing, updated);

        McpServerResponse response = mcpServerService.update(1L, request);

        assertEquals("updated-by-admin", response.getName());
        verify(mcpServerMapper).update(any(McpServer.class));
    }

    @Test
    @DisplayName("update() owner 可更新自己的资源，仅更新非 null 字段（PATCH 语义）")
    void update_owner_canUpdateOwnFields() {
        loginAsDeveloper(2L);
        McpServer existing = buildServer(1L, "old-name", 2L);
        when(mcpServerMapper.findById(1L)).thenReturn(existing);

        UpdateMcpServerRequest request = new UpdateMcpServerRequest();
        request.setName("new-name");
        request.setEnabled(false);
        // 其他字段为 null，不应被更新

        McpServer updated = buildServer(1L, "new-name", 2L);
        updated.setEnabled(false);
        when(mcpServerMapper.findById(1L)).thenReturn(existing, updated);

        McpServerResponse response = mcpServerService.update(1L, request);

        assertEquals("new-name", response.getName());
        assertFalse(response.getEnabled());
        verify(mcpServerMapper).update(argThat(s ->
                s.getName().equals("new-name")
                        && Boolean.FALSE.equals(s.getEnabled())
                        && s.getTransportType() == null  // 未更新
                        && s.getCommand() == null));      // 未更新
    }

    @Test
    @DisplayName("update() 变更传输类型为 sse 但未提供 url 应抛出 PARAM_INVALID")
    void update_changeTransportToSseWithoutUrl_shouldThrow() {
        loginAsDeveloper(2L);
        McpServer existing = buildServer(1L, "server", 2L);
        // existing 是 stdio 类型，有 command
        when(mcpServerMapper.findById(1L)).thenReturn(existing);

        UpdateMcpServerRequest request = new UpdateMcpServerRequest();
        request.setTransportType("sse");
        // 未提供 url

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.update(1L, request));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("url"));
        verify(mcpServerMapper, never()).update(any());
    }

    @Test
    @DisplayName("update() 变更传输类型为 stdio 但未提供 command 应抛出 PARAM_INVALID")
    void update_changeTransportToStdioWithoutCommand_shouldThrow() {
        loginAsDeveloper(2L);
        // existing 是 sse 类型，有 url
        McpServer existing = buildServer(1L, "server", 2L);
        existing.setTransportType("sse");
        existing.setCommand(null);
        existing.setUrl("https://old.example.com");
        when(mcpServerMapper.findById(1L)).thenReturn(existing);

        UpdateMcpServerRequest request = new UpdateMcpServerRequest();
        request.setTransportType("stdio");
        // 未提供 command

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.update(1L, request));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("command"));
        verify(mcpServerMapper, never()).update(any());
    }

    // ============ delete() 测试 ============

    @Test
    @DisplayName("delete() 资源不存在应抛出 MCP_SERVER_NOT_FOUND")
    void delete_notFound_shouldThrow() {
        loginAsAdmin();
        when(mcpServerMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.delete(999L));
        assertEquals(ErrorCode.MCP_SERVER_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("delete() 非 owner 且非 ADMIN 应抛出 AccessDeniedException")
    void delete_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        McpServer existing = buildServer(1L, "server", 3L);
        when(mcpServerMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class,
                () -> mcpServerService.delete(1L));
    }

    @Test
    @DisplayName("delete() 被 Agent 引用应抛出 RESOURCE_IN_USE")
    void delete_referencedByAgent_shouldThrow() {
        loginAsAdmin();
        McpServer existing = buildServer(1L, "server", 1L);
        when(mcpServerMapper.findById(1L)).thenReturn(existing);
        when(mcpServerMapper.countByAgentId(1L)).thenReturn(3);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.delete(1L));
        assertEquals(ErrorCode.RESOURCE_IN_USE, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("3"));
        verify(mcpServerMapper, never()).delete(anyLong());
    }

    @Test
    @DisplayName("delete() 无引用且为 owner 应删除成功")
    void delete_noReference_shouldSucceed() {
        loginAsDeveloper(2L);
        McpServer existing = buildServer(1L, "server", 2L);
        when(mcpServerMapper.findById(1L)).thenReturn(existing);
        when(mcpServerMapper.countByAgentId(1L)).thenReturn(0);

        mcpServerService.delete(1L);

        verify(mcpServerMapper).delete(1L);
    }

    // ============ testConnection() / getTools() 测试 ============

    @Test
    @DisplayName("testConnection() Phase 2 应返回骨架响应（connected=false）")
    void testConnection_phase2_shouldReturnNotImplemented() {
        loginAsAdmin();
        McpServer existing = buildServer(1L, "server", 1L);
        when(mcpServerMapper.findById(1L)).thenReturn(existing);

        McpConnectionTestResult result = mcpServerService.testConnection(1L);

        assertFalse(result.getConnected());
        assertTrue(result.getTools().isEmpty());
        assertNotNull(result.getMessage());
    }

    @Test
    @DisplayName("testConnection() 资源不存在应抛出 MCP_SERVER_NOT_FOUND")
    void testConnection_notFound_shouldThrow() {
        loginAsAdmin();
        when(mcpServerMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.testConnection(999L));
        assertEquals(ErrorCode.MCP_SERVER_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("getTools() Phase 2 应返回空列表")
    void getTools_phase2_shouldReturnEmptyList() {
        loginAsAdmin();
        McpServer existing = buildServer(1L, "server", 1L);
        when(mcpServerMapper.findById(1L)).thenReturn(existing);

        List<String> tools = mcpServerService.getTools(1L);

        assertTrue(tools.isEmpty());
    }

    @Test
    @DisplayName("getTools() 资源不存在应抛出 MCP_SERVER_NOT_FOUND")
    void getTools_notFound_shouldThrow() {
        loginAsAdmin();
        when(mcpServerMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> mcpServerService.getTools(999L));
        assertEquals(ErrorCode.MCP_SERVER_NOT_FOUND, ex.getErrorCode());
    }

    // ============ 辅助方法 ============

    /**
     * 以 ADMIN 身份登录（userId=1L）。
     */
    private void loginAsAdmin() {
        loginAs(new LoginUser(1L, "admin", null, "Admin",
                List.of("ADMIN"), List.of()));
    }

    /**
     * 以 DEVELOPER 身份登录，指定 userId。
     */
    private void loginAsDeveloper(Long userId) {
        loginAs(new LoginUser(userId, "developer" + userId, null, "Developer" + userId,
                List.of("DEVELOPER"),
                List.of("mcp_server:create", "mcp_server:read", "mcp_server:update",
                        "mcp_server:delete", "mcp_server:test")));
    }

    /**
     * 设置 SecurityContext 登录用户。
     */
    private void loginAs(LoginUser user) {
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(user, null, Collections.emptyList());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /**
     * 构建测试用 McpServer 实体（默认 stdio 传输类型）。
     */
    private McpServer buildServer(Long id, String name, Long ownerId) {
        McpServer server = new McpServer();
        server.setId(id);
        server.setName(name);
        server.setDescription("Test MCP Server");
        server.setTransportType("stdio");
        server.setCommand("npx");
        server.setArgs(List.of("-y", "@mcp/server-test"));
        server.setEnvVars(Map.of("API_KEY", "test-key"));
        server.setEnabled(true);
        server.setOwnerId(ownerId);
        server.setCreatedAt(OffsetDateTime.now());
        server.setUpdatedAt(OffsetDateTime.now());
        return server;
    }
}
