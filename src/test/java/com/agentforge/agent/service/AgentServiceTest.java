package com.agentforge.agent.service;

import com.agentforge.agent.dto.AgentMcpRequest;
import com.agentforge.agent.dto.AgentResponse;
import com.agentforge.agent.dto.CloneAgentRequest;
import com.agentforge.agent.dto.CreateAgentRequest;
import com.agentforge.agent.dto.UpdateAgentRequest;
import com.agentforge.agent.entity.Agent;
import com.agentforge.agent.entity.AgentMcp;
import com.agentforge.agent.mapper.AgentMapper;
import com.agentforge.agent.mapper.AgentMcpMapper;
import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.common.PageResult;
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
 * AgentService 单元测试，使用 Mockito 模拟 Mapper 层，使用真实 PermissionChecker。
 *
 * <p>测试维度：
 * <ul>
 *   <li>list()：分页查询，ADMIN/DEVELOPER 可见性</li>
 *   <li>getById()：资源存在/不存在，MCP 关联填充</li>
 *   <li>create()：默认值注入、MCP 关联保存</li>
 *   <li>update()：所有权校验、PATCH 语义、MCP 全量替换</li>
 *   <li>delete()：所有权校验、工作流引用检查</li>
 *   <li>clone()：复制配置 + MCP 关联，新 owner_id</li>
 *   <li>getTools()：Phase 2 骨架响应</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class AgentServiceTest {

    @Mock
    private AgentMapper agentMapper;

    @Mock
    private AgentMcpMapper agentMcpMapper;

    @Mock
    private McpServerMapper mcpServerMapper;

    private PermissionChecker permissionChecker;
    private AgentService agentService;

    @BeforeEach
    void setUp() {
        permissionChecker = new PermissionChecker();
        agentService = new AgentService(agentMapper, agentMcpMapper, mcpServerMapper, permissionChecker);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ============ list() 测试 ============

    @Test
    @DisplayName("list() ADMIN 可见全部")
    void list_admin_shouldSeeAll() {
        loginAsAdmin();
        when(agentMapper.findByPage(eq(0), eq(10), isNull(), eq(1L), eq(true)))
                .thenReturn(List.of(buildAgent(1L, "agent1", 1L), buildAgent(2L, "agent2", 2L)));
        when(agentMapper.count(isNull(), eq(1L), eq(true))).thenReturn(2L);

        PageResult<AgentResponse> result = agentService.list(1, 10, null);

        assertEquals(2, result.getItems().size());
        assertEquals(2L, result.getTotal());
        // 列表查询不填充 mcpServers
        assertNull(result.getItems().get(0).getMcpServers());
    }

    @Test
    @DisplayName("list() DEVELOPER 可见自己的 + 公开的")
    void list_developer_shouldSeeOwnAndPublic() {
        loginAsDeveloper(2L);
        when(agentMapper.findByPage(eq(0), eq(10), isNull(), eq(2L), eq(false)))
                .thenReturn(List.of(buildAgent(3L, "my-agent", 2L)));
        when(agentMapper.count(isNull(), eq(2L), eq(false))).thenReturn(1L);

        PageResult<AgentResponse> result = agentService.list(1, 10, null);

        assertEquals(1, result.getItems().size());
        assertEquals("my-agent", result.getItems().get(0).getName());
    }

    // ============ getById() 测试 ============

    @Test
    @DisplayName("getById() 资源存在应返回详情（含 MCP 关联）")
    void getById_existing_shouldReturnWithMcpAssociations() {
        loginAsAdmin();
        Agent agent = buildAgent(1L, "test-agent", 1L);
        when(agentMapper.findById(1L)).thenReturn(agent);
        when(agentMcpMapper.findByAgentId(1L)).thenReturn(List.of(
                buildAgentMcp(1L, 10L, "mcp-server-1", List.of("tool1", "tool2")),
                buildAgentMcp(1L, 11L, "mcp-server-2", List.of())
        ));

        AgentResponse response = agentService.getById(1L);

        assertEquals(1L, response.getId());
        assertEquals("test-agent", response.getName());
        assertEquals(2, response.getMcpServers().size());
        assertEquals("mcp-server-1", response.getMcpServers().get(0).getMcpServerName());
        assertEquals(List.of("tool1", "tool2"), response.getMcpServers().get(0).getEnabledTools());
    }

    @Test
    @DisplayName("getById() 资源不存在应抛出 AGENT_NOT_FOUND")
    void getById_notFound_shouldThrow() {
        loginAsAdmin();
        when(agentMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> agentService.getById(999L));
        assertEquals(ErrorCode.AGENT_NOT_FOUND, ex.getErrorCode());
    }

    // ============ create() 测试 ============

    @Test
    @DisplayName("create() 应注入默认值和 owner_id")
    void create_shouldInjectDefaultsAndOwnerId() {
        loginAsDeveloper(2L);
        CreateAgentRequest request = new CreateAgentRequest();
        request.setName("new-agent");
        request.setSystemPrompt("You are a helpful assistant");
        request.setLlmProvider("zhipu");
        request.setLlmModel("glm-4-flash");
        // llmParams, retryCount, retryBackoffMs, timeoutMs, isPublic 未设置，应使用默认值

        when(agentMapper.insert(any(Agent.class))).thenAnswer(invocation -> {
            Agent a = invocation.getArgument(0);
            a.setId(10L);
            return 1;
        });

        AgentResponse response = agentService.create(request);

        assertEquals(10L, response.getId());
        assertEquals("new-agent", response.getName());
        assertEquals(Map.of(), response.getLlmParams(), "llmParams 未设置时应默认为空 Map");
        assertEquals(3, response.getRetryCount(), "retryCount 默认应为 3");
        assertEquals(1000L, response.getRetryBackoffMs(), "retryBackoffMs 默认应为 1000");
        assertEquals(60000, response.getTimeoutMs(), "timeoutMs 默认应为 60000");
        assertFalse(response.getIsPublic(), "isPublic 默认应为 false");
        assertEquals(2L, response.getOwnerId());

        verify(agentMapper).insert(argThat(a ->
                a.getOwnerId().equals(2L)
                        && a.getRetryCount() == 3
                        && a.getRetryBackoffMs() == 1000L
                        && a.getTimeoutMs() == 60000
                        && Boolean.FALSE.equals(a.getIsPublic())));
    }

    @Test
    @DisplayName("create() 带 MCP 关联应校验存在性并批量插入")
    void create_withMcpAssociations_shouldValidateAndBatchInsert() {
        loginAsDeveloper(2L);
        CreateAgentRequest request = new CreateAgentRequest();
        request.setName("agent-with-mcp");
        request.setSystemPrompt("prompt");
        request.setLlmProvider("zhipu");
        request.setLlmModel("glm-4-flash");

        AgentMcpRequest mcpReq1 = new AgentMcpRequest();
        mcpReq1.setMcpServerId(10L);
        mcpReq1.setEnabledTools(List.of("tool1"));

        AgentMcpRequest mcpReq2 = new AgentMcpRequest();
        mcpReq2.setMcpServerId(11L);
        // enabledTools 为 null，应默认为空列表

        request.setMcpServers(List.of(mcpReq1, mcpReq2));

        // mock MCP 服务器存在且属于当前用户
        when(mcpServerMapper.findById(10L)).thenReturn(buildMcpServer(10L, "mcp1", 2L));
        when(mcpServerMapper.findById(11L)).thenReturn(buildMcpServer(11L, "mcp2", 2L));

        when(agentMapper.insert(any(Agent.class))).thenAnswer(invocation -> {
            Agent a = invocation.getArgument(0);
            a.setId(20L);
            return 1;
        });
        when(agentMcpMapper.findByAgentId(20L)).thenReturn(List.of());

        agentService.create(request);

        verify(agentMcpMapper).batchInsert(eq(20L), argThat(list -> {
            @SuppressWarnings("unchecked")
            List<AgentMcp> associations = (List<AgentMcp>) list;
            return associations.size() == 2
                    && associations.get(0).getMcpServerId().equals(10L)
                    && associations.get(0).getEnabledTools().equals(List.of("tool1"))
                    && associations.get(1).getMcpServerId().equals(11L)
                    && associations.get(1).getEnabledTools().equals(List.of());
        }));
    }

    @Test
    @DisplayName("create() MCP 服务器不存在应抛出 MCP_SERVER_NOT_FOUND")
    void create_mcpServerNotFound_shouldThrow() {
        loginAsDeveloper(2L);
        CreateAgentRequest request = new CreateAgentRequest();
        request.setName("bad-agent");
        request.setSystemPrompt("prompt");
        request.setLlmProvider("zhipu");
        request.setLlmModel("glm-4-flash");

        AgentMcpRequest mcpReq = new AgentMcpRequest();
        mcpReq.setMcpServerId(999L);
        request.setMcpServers(List.of(mcpReq));

        when(mcpServerMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> agentService.create(request));
        assertEquals(ErrorCode.MCP_SERVER_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("create() MCP 服务器不属于当前用户应抛出 AccessDeniedException")
    void create_mcpServerNotOwned_shouldThrow() {
        loginAsDeveloper(2L);
        CreateAgentRequest request = new CreateAgentRequest();
        request.setName("bad-agent");
        request.setSystemPrompt("prompt");
        request.setLlmProvider("zhipu");
        request.setLlmModel("glm-4-flash");

        AgentMcpRequest mcpReq = new AgentMcpRequest();
        mcpReq.setMcpServerId(10L);
        request.setMcpServers(List.of(mcpReq));

        // MCP 服务器属于其他用户
        when(mcpServerMapper.findById(10L)).thenReturn(buildMcpServer(10L, "mcp1", 3L));

        assertThrows(AccessDeniedException.class, () -> agentService.create(request));
    }

    // ============ update() 测试 ============

    @Test
    @DisplayName("update() 资源不存在应抛出 AGENT_NOT_FOUND")
    void update_notFound_shouldThrow() {
        loginAsAdmin();
        when(agentMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> agentService.update(999L, new UpdateAgentRequest()));
        assertEquals(ErrorCode.AGENT_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("update() 非 owner 且非 ADMIN 应抛出 AccessDeniedException")
    void update_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "agent", 3L);
        when(agentMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class,
                () -> agentService.update(1L, new UpdateAgentRequest()));
    }

    @Test
    @DisplayName("update() owner 更新字段应仅更新非 null 字段（PATCH 语义）")
    void update_owner_shouldUpdateOnlyNonNullFields() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "old-name", 2L);
        when(agentMapper.findById(1L)).thenReturn(existing, existing);

        UpdateAgentRequest request = new UpdateAgentRequest();
        request.setName("new-name");
        request.setLlmParams(Map.of("temperature", 0.5));
        // 其他字段为 null

        agentService.update(1L, request);

        verify(agentMapper).update(argThat(a ->
                a.getName().equals("new-name")
                        && a.getLlmParams().equals(Map.of("temperature", 0.5))
                        && a.getSystemPrompt() == null
                        && a.getLlmProvider() == null));
    }

    @Test
    @DisplayName("update() mcpServers 非 null 应全量替换关联")
    void update_withMcpServers_shouldReplaceAssociations() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "agent", 2L);
        when(agentMapper.findById(1L)).thenReturn(existing, existing);

        UpdateAgentRequest request = new UpdateAgentRequest();
        AgentMcpRequest mcpReq = new AgentMcpRequest();
        mcpReq.setMcpServerId(10L);
        request.setMcpServers(List.of(mcpReq));

        when(mcpServerMapper.findById(10L)).thenReturn(buildMcpServer(10L, "mcp1", 2L));
        when(agentMcpMapper.findByAgentId(1L)).thenReturn(List.of());

        agentService.update(1L, request);

        verify(agentMcpMapper).deleteByAgentId(1L);
        verify(agentMcpMapper).batchInsert(eq(1L), anyList());
    }

    @Test
    @DisplayName("update() mcpServers 为空列表应清除所有关联")
    void update_emptyMcpServers_shouldClearAssociations() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "agent", 2L);
        when(agentMapper.findById(1L)).thenReturn(existing, existing);

        UpdateAgentRequest request = new UpdateAgentRequest();
        request.setMcpServers(List.of()); // 空列表

        when(agentMcpMapper.findByAgentId(1L)).thenReturn(List.of());

        agentService.update(1L, request);

        verify(agentMcpMapper).deleteByAgentId(1L);
        verify(agentMcpMapper, never()).batchInsert(anyLong(), anyList());
    }

    @Test
    @DisplayName("update() mcpServers 为 null 不应更新关联")
    void update_nullMcpServers_shouldNotTouchAssociations() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "agent", 2L);
        when(agentMapper.findById(1L)).thenReturn(existing, existing);

        UpdateAgentRequest request = new UpdateAgentRequest();
        request.setName("new-name");
        // mcpServers 为 null
        when(agentMcpMapper.findByAgentId(1L)).thenReturn(List.of());

        agentService.update(1L, request);

        verify(agentMcpMapper, never()).deleteByAgentId(anyLong());
        verify(agentMcpMapper, never()).batchInsert(anyLong(), anyList());
    }

    // ============ delete() 测试 ============

    @Test
    @DisplayName("delete() 资源不存在应抛出 AGENT_NOT_FOUND")
    void delete_notFound_shouldThrow() {
        loginAsAdmin();
        when(agentMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> agentService.delete(999L));
        assertEquals(ErrorCode.AGENT_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("delete() 非 owner 应抛出 AccessDeniedException")
    void delete_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "agent", 3L);
        when(agentMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class, () -> agentService.delete(1L));
    }

    @Test
    @DisplayName("delete() 被工作流节点引用应抛出 RESOURCE_IN_USE")
    void delete_referencedByWorkflow_shouldThrow() {
        loginAsAdmin();
        Agent existing = buildAgent(1L, "agent", 1L);
        when(agentMapper.findById(1L)).thenReturn(existing);
        when(agentMapper.countByWorkflowNode(1L)).thenReturn(2);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> agentService.delete(1L));
        assertEquals(ErrorCode.RESOURCE_IN_USE, ex.getErrorCode());
        verify(agentMapper, never()).delete(anyLong());
    }

    @Test
    @DisplayName("delete() 无引用应删除成功")
    void delete_noReference_shouldSucceed() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "agent", 2L);
        when(agentMapper.findById(1L)).thenReturn(existing);
        when(agentMapper.countByWorkflowNode(1L)).thenReturn(0);

        agentService.delete(1L);

        verify(agentMapper).delete(1L);
    }

    // ============ clone() 测试 ============

    @Test
    @DisplayName("clone() 应复制配置和 MCP 关联，新 owner_id 为当前用户")
    void clone_shouldCopyConfigAndAssociations() {
        loginAsDeveloper(5L); // 克隆者 userId=5
        Agent source = buildAgent(1L, "source-agent", 1L); // 源 Agent owner=1
        source.setIsPublic(true);
        when(agentMapper.findById(1L)).thenReturn(source);

        // mock 源 Agent 的 MCP 关联
        List<AgentMcp> sourceAssociations = List.of(
                buildAgentMcp(1L, 10L, "mcp1", List.of("tool1")),
                buildAgentMcp(1L, 11L, "mcp2", List.of())
        );
        when(agentMcpMapper.findByAgentId(1L)).thenReturn(sourceAssociations);

        // mock insert 后回填新 ID
        when(agentMapper.insert(any(Agent.class))).thenAnswer(invocation -> {
            Agent a = invocation.getArgument(0);
            a.setId(100L);
            return 1;
        });
        when(agentMcpMapper.findByAgentId(100L)).thenReturn(sourceAssociations);

        CloneAgentRequest request = new CloneAgentRequest();
        request.setNewName("cloned-agent");

        AgentResponse response = agentService.clone(1L, request);

        assertEquals(100L, response.getId());
        assertEquals("cloned-agent", response.getName());
        assertEquals(5L, response.getOwnerId(), "克隆后的 owner_id 应为当前用户");
        assertFalse(response.getIsPublic(), "克隆后的 isPublic 应为 false");

        // 验证复制了 MCP 关联
        verify(agentMcpMapper).batchInsert(eq(100L), argThat(list -> {
            @SuppressWarnings("unchecked")
            List<AgentMcp> associations = (List<AgentMcp>) list;
            return associations.size() == 2;
        }));
    }

    @Test
    @DisplayName("clone() 源 Agent 不存在应抛出 AGENT_NOT_FOUND")
    void clone_sourceNotFound_shouldThrow() {
        loginAsAdmin();
        when(agentMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> agentService.clone(999L, new CloneAgentRequest()));
        assertEquals(ErrorCode.AGENT_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("clone() 源 Agent 无 MCP 关联不应调用 batchInsert")
    void clone_noAssociations_shouldNotCallBatchInsert() {
        loginAsDeveloper(5L);
        Agent source = buildAgent(1L, "source", 1L);
        when(agentMapper.findById(1L)).thenReturn(source);
        when(agentMcpMapper.findByAgentId(1L)).thenReturn(List.of());
        when(agentMapper.insert(any(Agent.class))).thenAnswer(invocation -> {
            Agent a = invocation.getArgument(0);
            a.setId(100L);
            return 1;
        });
        when(agentMcpMapper.findByAgentId(100L)).thenReturn(List.of());

        CloneAgentRequest request = new CloneAgentRequest();
        request.setNewName("cloned");

        agentService.clone(1L, request);

        verify(agentMcpMapper, never()).batchInsert(anyLong(), anyList());
    }

    // ============ getTools() 测试 ============

    @Test
    @DisplayName("getTools() Phase 2 应返回空列表")
    void getTools_phase2_shouldReturnEmptyList() {
        loginAsAdmin();
        Agent agent = buildAgent(1L, "agent", 1L);
        when(agentMapper.findById(1L)).thenReturn(agent);

        List<String> tools = agentService.getTools(1L);

        assertTrue(tools.isEmpty());
    }

    @Test
    @DisplayName("getTools() 资源不存在应抛出 AGENT_NOT_FOUND")
    void getTools_notFound_shouldThrow() {
        loginAsAdmin();
        when(agentMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> agentService.getTools(999L));
        assertEquals(ErrorCode.AGENT_NOT_FOUND, ex.getErrorCode());
    }

    // ============ updateVisibility() 测试 ============

    @Test
    @DisplayName("updateVisibility() owner 切换为公开应成功，仅更新 is_public 字段")
    void updateVisibility_owner_shouldSucceed() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "agent", 2L);
        existing.setIsPublic(false);
        // 第二次 findById 返回更新后的对象（isPublic=true）
        Agent updated = buildAgent(1L, "agent", 2L);
        updated.setIsPublic(true);
        when(agentMapper.findById(1L)).thenReturn(existing, updated);
        when(agentMcpMapper.findByAgentId(1L)).thenReturn(List.of());

        AgentResponse response = agentService.updateVisibility(1L, true);

        assertTrue(response.getIsPublic(), "isPublic 应为 true");
        // 验证仅更新 is_public 字段（其他字段为 null）
        verify(agentMapper).update(argThat(a ->
                a.getId().equals(1L)
                        && Boolean.TRUE.equals(a.getIsPublic())
                        && a.getName() == null
                        && a.getSystemPrompt() == null));
    }

    @Test
    @DisplayName("updateVisibility() 非 owner 应抛出 AccessDeniedException")
    void updateVisibility_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        Agent existing = buildAgent(1L, "agent", 3L); // owner=3，非当前用户
        when(agentMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class,
                () -> agentService.updateVisibility(1L, true));
        verify(agentMapper, never()).update(any(Agent.class));
    }

    @Test
    @DisplayName("updateVisibility() 资源不存在应抛出 AGENT_NOT_FOUND")
    void updateVisibility_notFound_shouldThrow() {
        loginAsAdmin();
        when(agentMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> agentService.updateVisibility(999L, true));
        assertEquals(ErrorCode.AGENT_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("updateVisibility() ADMIN 可切换他人资源")
    void updateVisibility_adminCanToggleOthers_shouldSucceed() {
        loginAsAdmin(); // ADMIN userId=1
        Agent existing = buildAgent(1L, "agent", 99L); // owner=99，非 ADMIN
        existing.setIsPublic(false);
        // 第二次 findById 返回更新后的对象（isPublic=true）
        Agent updated = buildAgent(1L, "agent", 99L);
        updated.setIsPublic(true);
        when(agentMapper.findById(1L)).thenReturn(existing, updated);
        when(agentMcpMapper.findByAgentId(1L)).thenReturn(List.of());

        AgentResponse response = agentService.updateVisibility(1L, true);

        assertTrue(response.getIsPublic(), "ADMIN 应能切换他人资源可见性");
        verify(agentMapper).update(argThat(a ->
                a.getId().equals(1L) && Boolean.TRUE.equals(a.getIsPublic())));
    }

    // ============ 辅助方法 ============

    private void loginAsAdmin() {
        loginAs(new LoginUser(1L, "admin", null, "Admin",
                List.of("ADMIN"), List.of()));
    }

    private void loginAsDeveloper(Long userId) {
        loginAs(new LoginUser(userId, "dev" + userId, null, "Dev" + userId,
                List.of("DEVELOPER"),
                List.of("agent:create", "agent:read", "agent:update",
                        "agent:delete", "agent:clone")));
    }

    private void loginAs(LoginUser user) {
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(user, null, Collections.emptyList());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private Agent buildAgent(Long id, String name, Long ownerId) {
        Agent agent = new Agent();
        agent.setId(id);
        agent.setName(name);
        agent.setDescription("Test Agent");
        agent.setSystemPrompt("You are a test assistant");
        agent.setLlmProvider("zhipu");
        agent.setLlmModel("glm-4-flash");
        agent.setLlmParams(Map.of("temperature", 0.7));
        agent.setRetryCount(3);
        agent.setRetryBackoffMs(1000L);
        agent.setTimeoutMs(60000);
        agent.setOwnerId(ownerId);
        agent.setIsPublic(false);
        agent.setCreatedAt(OffsetDateTime.now());
        agent.setUpdatedAt(OffsetDateTime.now());
        return agent;
    }

    private AgentMcp buildAgentMcp(Long agentId, Long mcpServerId, String mcpServerName, List<String> enabledTools) {
        AgentMcp agentMcp = new AgentMcp();
        agentMcp.setAgentId(agentId);
        agentMcp.setMcpServerId(mcpServerId);
        agentMcp.setMcpServerName(mcpServerName);
        agentMcp.setEnabledTools(enabledTools);
        agentMcp.setCreatedAt(OffsetDateTime.now());
        return agentMcp;
    }

    private McpServer buildMcpServer(Long id, String name, Long ownerId) {
        McpServer server = new McpServer();
        server.setId(id);
        server.setName(name);
        server.setTransportType("stdio");
        server.setCommand("npx");
        server.setArgs(List.of("-y", "@mcp/server-test"));
        server.setEnvVars(Map.of());
        server.setEnabled(true);
        server.setOwnerId(ownerId);
        server.setCreatedAt(OffsetDateTime.now());
        server.setUpdatedAt(OffsetDateTime.now());
        return server;
    }
}
