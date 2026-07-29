package com.agentforge.workflow.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.common.PageResult;
import com.agentforge.security.LoginUser;
import com.agentforge.security.PermissionChecker;
import com.agentforge.workflow.dto.CloneWorkflowRequest;
import com.agentforge.workflow.dto.CreateWorkflowRequest;
import com.agentforge.workflow.dto.UpdateWorkflowRequest;
import com.agentforge.workflow.dto.ValidateWorkflowRequest;
import com.agentforge.workflow.dto.ValidationResult;
import com.agentforge.workflow.dto.WorkflowEdgeRequest;
import com.agentforge.workflow.dto.WorkflowNodeRequest;
import com.agentforge.workflow.dto.WorkflowResponse;
import com.agentforge.workflow.entity.Workflow;
import com.agentforge.workflow.entity.WorkflowEdge;
import com.agentforge.workflow.entity.WorkflowNode;
import com.agentforge.workflow.mapper.WorkflowEdgeMapper;
import com.agentforge.workflow.mapper.WorkflowMapper;
import com.agentforge.workflow.mapper.WorkflowNodeMapper;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * WorkflowService 单元测试。
 *
 * <p>测试维度：
 * <ul>
 *   <li>list() / getById()：查询和权限过滤</li>
 *   <li>create()：创建工作流 + 节点 + 边</li>
 *   <li>update()：状态限制、所有权校验、全量替换</li>
 *   <li>delete()：所有权校验</li>
 *   <li>validate()：DAG 校验通过/失败</li>
 *   <li>publish()：DAG 校验失败拒绝发布、成功递增版本</li>
 *   <li>clone()：复制配置 + 节点 + 边</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class WorkflowServiceTest {

    @Mock
    private WorkflowMapper workflowMapper;

    @Mock
    private WorkflowNodeMapper workflowNodeMapper;

    @Mock
    private WorkflowEdgeMapper workflowEdgeMapper;

    private PermissionChecker permissionChecker;
    private WorkflowService workflowService;

    @BeforeEach
    void setUp() {
        permissionChecker = new PermissionChecker();
        workflowService = new WorkflowService(workflowMapper, workflowNodeMapper,
                workflowEdgeMapper, permissionChecker);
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
        when(workflowMapper.findByPage(eq(0), eq(10), isNull(), eq(1L), eq(true)))
                .thenReturn(List.of(buildWorkflow(1L, "wf1", 1L), buildWorkflow(2L, "wf2", 2L)));
        when(workflowMapper.count(isNull(), eq(1L), eq(true))).thenReturn(2L);

        PageResult<WorkflowResponse> result = workflowService.list(1, 10, null);

        assertEquals(2, result.getItems().size());
        assertNull(result.getItems().get(0).getNodes(), "列表查询不应返回 nodes");
    }

    // ============ getById() 测试 ============

    @Test
    @DisplayName("getById() 资源存在应返回详情（含节点和边）")
    void getById_existing_shouldReturnWithGraph() {
        loginAsAdmin();
        Workflow wf = buildWorkflow(1L, "test-wf", 1L);
        when(workflowMapper.findById(1L)).thenReturn(wf);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of(
                buildNode(1L, 1L, "A"), buildNode(2L, 1L, "B")
        ));
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of(
                buildEdge(1L, 1L, "A", "B")
        ));

        WorkflowResponse response = workflowService.getById(1L);

        assertEquals(1L, response.getId());
        assertEquals(2, response.getNodes().size());
        assertEquals(1, response.getEdges().size());
        assertEquals("A", response.getNodes().get(0).getNodeKey());
    }

    @Test
    @DisplayName("getById() 资源不存在应抛出 WORKFLOW_NOT_FOUND")
    void getById_notFound_shouldThrow() {
        loginAsAdmin();
        when(workflowMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> workflowService.getById(999L));
        assertEquals(ErrorCode.WORKFLOW_NOT_FOUND, ex.getErrorCode());
    }

    // ============ create() 测试 ============

    @Test
    @DisplayName("create() 应注入默认值和 owner_id")
    void create_shouldInjectDefaults() {
        loginAsDeveloper(2L);
        CreateWorkflowRequest request = new CreateWorkflowRequest();
        request.setName("new-wf");

        when(workflowMapper.insert(any(Workflow.class))).thenAnswer(invocation -> {
            Workflow w = invocation.getArgument(0);
            w.setId(10L);
            return 1;
        });
        when(workflowNodeMapper.findByWorkflowId(10L)).thenReturn(List.of());
        when(workflowEdgeMapper.findByWorkflowId(10L)).thenReturn(List.of());

        WorkflowResponse response = workflowService.create(request);

        assertEquals(10L, response.getId());
        assertEquals("DRAFT", response.getStatus());
        assertEquals(1, response.getVersion());
        assertFalse(response.getIsPublic());
        assertEquals(2L, response.getOwnerId());

        verify(workflowMapper).insert(argThat(w ->
                w.getStatus().equals("DRAFT")
                        && w.getVersion() == 1
                        && Boolean.FALSE.equals(w.getIsPublic())
                        && w.getOwnerId().equals(2L)));
    }

    @Test
    @DisplayName("create() 带节点和边应保存")
    void create_withNodesAndEdges_shouldSave() {
        loginAsDeveloper(2L);
        CreateWorkflowRequest request = new CreateWorkflowRequest();
        request.setName("wf-with-graph");
        request.setNodes(List.of(
                buildNodeRequest("A"), buildNodeRequest("B")
        ));
        request.setEdges(List.of(
                buildEdgeRequest("A", "B")
        ));

        when(workflowMapper.insert(any(Workflow.class))).thenAnswer(invocation -> {
            Workflow w = invocation.getArgument(0);
            w.setId(10L);
            return 1;
        });
        when(workflowNodeMapper.findByWorkflowId(10L)).thenReturn(List.of());
        when(workflowEdgeMapper.findByWorkflowId(10L)).thenReturn(List.of());

        workflowService.create(request);

        verify(workflowNodeMapper).batchInsert(eq(10L), anyList());
        verify(workflowEdgeMapper).batchInsert(eq(10L), anyList());
    }

    // ============ update() 测试 ============

    @Test
    @DisplayName("update() 资源不存在应抛出 WORKFLOW_NOT_FOUND")
    void update_notFound_shouldThrow() {
        loginAsAdmin();
        when(workflowMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> workflowService.update(999L, new UpdateWorkflowRequest()));
        assertEquals(ErrorCode.WORKFLOW_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("update() 非 owner 应抛出 AccessDeniedException")
    void update_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        Workflow existing = buildWorkflow(1L, "wf", 3L);
        when(workflowMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class,
                () -> workflowService.update(1L, new UpdateWorkflowRequest()));
    }

    @Test
    @DisplayName("update() PUBLISHED 状态应拒绝更新")
    void update_publishedStatus_shouldThrow() {
        loginAsAdmin();
        Workflow existing = buildWorkflow(1L, "wf", 1L);
        existing.setStatus("PUBLISHED");
        when(workflowMapper.findById(1L)).thenReturn(existing);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> workflowService.update(1L, new UpdateWorkflowRequest()));
        assertEquals(ErrorCode.WORKFLOW_STATUS_NOT_ALLOWED, ex.getErrorCode());
    }

    @Test
    @DisplayName("update() DRAFT 状态 + nodes 非 null 应全量替换节点")
    void update_draftWithNodes_shouldReplaceNodes() {
        loginAsDeveloper(2L);
        Workflow existing = buildWorkflow(1L, "wf", 2L);
        when(workflowMapper.findById(1L)).thenReturn(existing, existing);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of());
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of());

        UpdateWorkflowRequest request = new UpdateWorkflowRequest();
        request.setName("updated");
        request.setNodes(List.of(buildNodeRequest("X"), buildNodeRequest("Y")));

        workflowService.update(1L, request);

        verify(workflowNodeMapper).deleteByWorkflowId(1L);
        verify(workflowNodeMapper).batchInsert(eq(1L), anyList());
    }

    @Test
    @DisplayName("update() nodes 为 null 不应更新节点")
    void update_nullNodes_shouldNotTouchNodes() {
        loginAsDeveloper(2L);
        Workflow existing = buildWorkflow(1L, "wf", 2L);
        when(workflowMapper.findById(1L)).thenReturn(existing, existing);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of());
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of());

        UpdateWorkflowRequest request = new UpdateWorkflowRequest();
        request.setName("updated");
        // nodes 为 null

        workflowService.update(1L, request);

        verify(workflowNodeMapper, never()).deleteByWorkflowId(anyLong());
        verify(workflowNodeMapper, never()).batchInsert(anyLong(), anyList());
    }

    // ============ delete() 测试 ============

    @Test
    @DisplayName("delete() 非 owner 应抛出 AccessDeniedException")
    void delete_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        Workflow existing = buildWorkflow(1L, "wf", 3L);
        when(workflowMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class, () -> workflowService.delete(1L));
    }

    @Test
    @DisplayName("delete() owner 应删除成功")
    void delete_owner_shouldSucceed() {
        loginAsDeveloper(2L);
        Workflow existing = buildWorkflow(1L, "wf", 2L);
        when(workflowMapper.findById(1L)).thenReturn(existing);

        workflowService.delete(1L);

        verify(workflowMapper).delete(1L);
    }

    // ============ validate() 测试 ============

    @Test
    @DisplayName("validate() 正常 DAG 应返回 valid=true")
    void validate_validDag_shouldReturnTrue() {
        loginAsAdmin();
        ValidateWorkflowRequest request = new ValidateWorkflowRequest();
        request.setNodes(List.of(buildNodeRequest("A"), buildNodeRequest("B")));
        request.setEdges(List.of(buildEdgeRequest("A", "B")));

        ValidationResult result = workflowService.validate(request);

        assertTrue(result.getValid());
        assertTrue(result.getErrors().isEmpty());
    }

    @Test
    @DisplayName("validate() 有环应返回 valid=false")
    void validate_cyclicDag_shouldReturnFalse() {
        loginAsAdmin();
        ValidateWorkflowRequest request = new ValidateWorkflowRequest();
        request.setNodes(List.of(buildNodeRequest("A"), buildNodeRequest("B")));
        request.setEdges(List.of(
                buildEdgeRequest("A", "B"), buildEdgeRequest("B", "A")
        ));

        ValidationResult result = workflowService.validate(request);

        assertFalse(result.getValid());
        assertFalse(result.getErrors().isEmpty());
    }

    // ============ publish() 测试 ============

    @Test
    @DisplayName("publish() DAG 校验失败应拒绝发布")
    void publish_invalidDag_shouldThrow() {
        loginAsAdmin();
        Workflow existing = buildWorkflow(1L, "wf", 1L);
        existing.setStatus("DRAFT");
        when(workflowMapper.findById(1L)).thenReturn(existing);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of(
                buildNode(1L, 1L, "A"), buildNode(2L, 1L, "B")
        ));
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of(
                buildEdge(1L, 1L, "A", "B"), buildEdge(2L, 1L, "B", "A") // 环
        ));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> workflowService.publish(1L));
        assertEquals(ErrorCode.WORKFLOW_VALIDATION_FAILED, ex.getErrorCode());
        verify(workflowMapper, never()).updateStatus(anyLong(), anyString(), anyInt());
    }

    @Test
    @DisplayName("publish() DAG 校验通过应更新状态为 PUBLISHED 并递增版本")
    void publish_validDag_shouldUpdateStatusAndVersion() {
        loginAsAdmin();
        Workflow existing = buildWorkflow(1L, "wf", 1L);
        existing.setStatus("DRAFT");
        existing.setVersion(2);
        when(workflowMapper.findById(1L)).thenReturn(existing, existing);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of(
                buildNode(1L, 1L, "A"), buildNode(2L, 1L, "B")
        ));
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of(
                buildEdge(1L, 1L, "A", "B")
        ));

        workflowService.publish(1L);

        verify(workflowMapper).updateStatus(eq(1L), eq("PUBLISHED"), eq(3));
    }

    @Test
    @DisplayName("publish() 已是 PUBLISHED 状态应拒绝")
    void publish_alreadyPublished_shouldThrow() {
        loginAsAdmin();
        Workflow existing = buildWorkflow(1L, "wf", 1L);
        existing.setStatus("PUBLISHED");
        when(workflowMapper.findById(1L)).thenReturn(existing);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> workflowService.publish(1L));
        assertEquals(ErrorCode.WORKFLOW_STATUS_NOT_ALLOWED, ex.getErrorCode());
    }

    @Test
    @DisplayName("publish() 非 owner 应拒绝")
    void publish_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        Workflow existing = buildWorkflow(1L, "wf", 3L);
        when(workflowMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class, () -> workflowService.publish(1L));
    }

    // ============ clone() 测试 ============

    @Test
    @DisplayName("clone() 应复制配置 + 节点 + 边")
    void clone_shouldCopyAll() {
        loginAsDeveloper(5L);
        Workflow source = buildWorkflow(1L, "source-wf", 1L);
        source.setIsPublic(true);
        when(workflowMapper.findById(1L)).thenReturn(source);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of(
                buildNode(1L, 1L, "A"), buildNode(2L, 1L, "B")
        ));
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of(
                buildEdge(1L, 1L, "A", "B")
        ));
        when(workflowMapper.insert(any(Workflow.class))).thenAnswer(invocation -> {
            Workflow w = invocation.getArgument(0);
            w.setId(100L);
            return 1;
        });
        when(workflowNodeMapper.findByWorkflowId(100L)).thenReturn(List.of());
        when(workflowEdgeMapper.findByWorkflowId(100L)).thenReturn(List.of());

        CloneWorkflowRequest request = new CloneWorkflowRequest();
        request.setNewName("cloned-wf");

        WorkflowResponse response = workflowService.clone(1L, request);

        assertEquals(100L, response.getId());
        assertEquals("cloned-wf", response.getName());
        assertEquals("DRAFT", response.getStatus());
        assertEquals(1, response.getVersion());
        assertEquals(5L, response.getOwnerId(), "克隆后 owner 应为当前用户");
        assertFalse(response.getIsPublic(), "克隆后 isPublic 应为 false");

        verify(workflowNodeMapper).batchInsert(eq(100L), anyList());
        verify(workflowEdgeMapper).batchInsert(eq(100L), anyList());
    }

    @Test
    @DisplayName("clone() 源工作流不存在应抛出 WORKFLOW_NOT_FOUND")
    void clone_sourceNotFound_shouldThrow() {
        loginAsAdmin();
        when(workflowMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> workflowService.clone(999L, new CloneWorkflowRequest()));
        assertEquals(ErrorCode.WORKFLOW_NOT_FOUND, ex.getErrorCode());
    }

    // ============ updateVisibility() 测试 ============

    @Test
    @DisplayName("updateVisibility() owner 切换为公开应成功，仅更新 is_public 字段")
    void updateVisibility_owner_shouldSucceed() {
        loginAsDeveloper(2L);
        Workflow existing = buildWorkflow(1L, "wf", 2L);
        existing.setIsPublic(false);
        // findById 第一次返回 existing，第二次返回更新后的
        when(workflowMapper.findById(1L)).thenReturn(existing, existing);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of());
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of());

        workflowService.updateVisibility(1L, true);

        // 验证仅更新 is_public 字段（其他字段为 null）
        verify(workflowMapper).update(argThat(w ->
                w.getId().equals(1L)
                        && Boolean.TRUE.equals(w.getIsPublic())
                        && w.getName() == null
                        && w.getStatus() == null));
    }

    @Test
    @DisplayName("updateVisibility() 非 owner 应抛出 AccessDeniedException")
    void updateVisibility_notOwner_shouldThrow() {
        loginAsDeveloper(2L);
        Workflow existing = buildWorkflow(1L, "wf", 3L); // owner=3，非当前用户
        when(workflowMapper.findById(1L)).thenReturn(existing);

        assertThrows(AccessDeniedException.class,
                () -> workflowService.updateVisibility(1L, true));
        verify(workflowMapper, never()).update(any(Workflow.class));
    }

    @Test
    @DisplayName("updateVisibility() 资源不存在应抛出 WORKFLOW_NOT_FOUND")
    void updateVisibility_notFound_shouldThrow() {
        loginAsAdmin();
        when(workflowMapper.findById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> workflowService.updateVisibility(999L, true));
        assertEquals(ErrorCode.WORKFLOW_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("updateVisibility() PUBLISHED 状态也可切换可见性（与 update() 不同）")
    void updateVisibility_publishedStatus_shouldSucceed() {
        loginAsAdmin();
        Workflow existing = buildWorkflow(1L, "wf", 1L);
        existing.setStatus("PUBLISHED"); // PUBLISHED 状态
        existing.setIsPublic(false);
        // 第二次 findById 返回更新后的对象（isPublic=true）
        Workflow updated = buildWorkflow(1L, "wf", 1L);
        updated.setStatus("PUBLISHED");
        updated.setIsPublic(true);
        when(workflowMapper.findById(1L)).thenReturn(existing, updated);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of());
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of());

        WorkflowResponse response = workflowService.updateVisibility(1L, true);

        assertTrue(response.getIsPublic(), "PUBLISHED 状态下也应能切换可见性");
        verify(workflowMapper).update(any(Workflow.class));
    }

    @Test
    @DisplayName("updateVisibility() ADMIN 可切换他人资源")
    void updateVisibility_adminCanToggleOthers_shouldSucceed() {
        loginAsAdmin(); // ADMIN userId=1
        Workflow existing = buildWorkflow(1L, "wf", 99L); // owner=99，非 ADMIN
        existing.setIsPublic(false);
        when(workflowMapper.findById(1L)).thenReturn(existing, existing);
        when(workflowNodeMapper.findByWorkflowId(1L)).thenReturn(List.of());
        when(workflowEdgeMapper.findByWorkflowId(1L)).thenReturn(List.of());

        workflowService.updateVisibility(1L, true);

        verify(workflowMapper).update(argThat(w ->
                w.getId().equals(1L) && Boolean.TRUE.equals(w.getIsPublic())));
    }

    // ============ 辅助方法 ============

    private void loginAsAdmin() {
        loginAs(new LoginUser(1L, "admin", null, "Admin",
                List.of("ADMIN"), List.of()));
    }

    private void loginAsDeveloper(Long userId) {
        loginAs(new LoginUser(userId, "dev" + userId, null, "Dev" + userId,
                List.of("DEVELOPER"),
                List.of("workflow:create", "workflow:read", "workflow:update",
                        "workflow:delete", "workflow:clone", "workflow:validate")));
    }

    private void loginAs(LoginUser user) {
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(user, null, Collections.emptyList());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private Workflow buildWorkflow(Long id, String name, Long ownerId) {
        Workflow wf = new Workflow();
        wf.setId(id);
        wf.setName(name);
        wf.setDescription("Test Workflow");
        wf.setStatus("DRAFT");
        wf.setVersion(1);
        wf.setOwnerId(ownerId);
        wf.setIsPublic(false);
        wf.setCreatedAt(OffsetDateTime.now());
        wf.setUpdatedAt(OffsetDateTime.now());
        return wf;
    }

    private WorkflowNode buildNode(Long id, Long workflowId, String nodeKey) {
        WorkflowNode node = new WorkflowNode();
        node.setId(id);
        node.setWorkflowId(workflowId);
        node.setNodeKey(nodeKey);
        node.setInputStrategy("ALL");
        node.setPositionX(0);
        node.setPositionY(0);
        node.setCreatedAt(OffsetDateTime.now());
        node.setUpdatedAt(OffsetDateTime.now());
        return node;
    }

    private WorkflowEdge buildEdge(Long id, Long workflowId, String source, String target) {
        WorkflowEdge edge = new WorkflowEdge();
        edge.setId(id);
        edge.setWorkflowId(workflowId);
        edge.setSourceNodeKey(source);
        edge.setTargetNodeKey(target);
        edge.setCreatedAt(OffsetDateTime.now());
        return edge;
    }

    private WorkflowNodeRequest buildNodeRequest(String key) {
        WorkflowNodeRequest req = new WorkflowNodeRequest();
        req.setNodeKey(key);
        req.setInputStrategy("ALL");
        req.setPositionX(0);
        req.setPositionY(0);
        return req;
    }

    private WorkflowEdgeRequest buildEdgeRequest(String source, String target) {
        WorkflowEdgeRequest req = new WorkflowEdgeRequest();
        req.setSourceNodeKey(source);
        req.setTargetNodeKey(target);
        return req;
    }
}
