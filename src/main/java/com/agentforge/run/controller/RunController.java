package com.agentforge.run.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.run.dto.CreateRunRequest;
import com.agentforge.run.dto.NodeRunResponse;
import com.agentforge.run.dto.RunListResponse;
import com.agentforge.run.dto.RunResponse;
import com.agentforge.run.service.RunQueryService;
import com.agentforge.run.service.WorkflowExecutorService;
import com.agentforge.security.PermissionChecker;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 工作流执行管理 API，对应 /api/v1 端点下的 runs 相关路由。
 *
 * <p>提供工作流执行触发、执行历史查询、执行详情查询、节点执行详情查询和执行终止接口。
 *
 * <p>权限要求：
 * <ul>
 *   <li>POST /workflows/{id}/runs：需要 {@code workflow:execute} 权限</li>
 *   <li>GET /runs：需要 {@code run:read} 权限（非 ADMIN 用户只能查询自己触发的记录）</li>
 *   <li>GET /runs/{runId}：需要 {@code run:read} 权限</li>
 *   <li>GET /runs/{runId}/nodes/{nodeKey}：需要 {@code run:read} 权限</li>
 *   <li>POST /runs/{runId}/terminate：需要 {@code run:terminate} 权限（仅触发者或 ADMIN 可终止）</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1")
public class RunController {

    private final WorkflowExecutorService workflowExecutorService;
    private final RunQueryService runQueryService;
    private final PermissionChecker permissionChecker;

    /**
     * 构造器注入所有依赖。
     *
     * @param workflowExecutorService 工作流执行编排服务
     * @param runQueryService         执行记录查询服务
     * @param permissionChecker       权限校验器，用于获取当前用户 ID
     */
    public RunController(WorkflowExecutorService workflowExecutorService,
                         RunQueryService runQueryService,
                         PermissionChecker permissionChecker) {
        this.workflowExecutorService = workflowExecutorService;
        this.runQueryService = runQueryService;
        this.permissionChecker = permissionChecker;
    }

    /**
     * 触发工作流执行，需要 {@code workflow:execute} 权限。
     *
     * <p>同步返回执行记录 ID（runId），工作流在后台异步执行。
     * 创建执行记录后立即查询并返回完整的 RunResponse（含基本信息，不含 nodeRuns 终态）。
     *
     * @param id      工作流 ID
     * @param request 创建请求，包含工作流输入文本
     * @return 执行记录详情
     */
    @PostMapping("/workflows/{id}/runs")
    @PreAuthorize("@permissionChecker.check('workflow:execute')")
    public ApiResponse<RunResponse> startRun(@PathVariable Long id,
                                             @Valid @RequestBody CreateRunRequest request) {
        Long userId = permissionChecker.getCurrentUserId();
        Long runId = workflowExecutorService.startRun(id, request.getInput(), userId);
        return ApiResponse.success(runQueryService.getRunDetail(runId));
    }

    /**
     * 分页查询执行历史，需要 {@code run:read} 权限。
     *
     * <p>支持按工作流 ID、状态、触发者过滤。非 ADMIN 用户只能查询自己触发的记录。
     *
     * @param page        页码（从 1 开始，默认 1）
     * @param size        每页记录数（默认 20）
     * @param workflowId  工作流 ID 过滤条件，可选
     * @param status      状态过滤条件（PENDING/RUNNING/SUCCESS/FAILED/TERMINATED），可选
     * @param triggeredBy 触发者用户 ID 过滤条件，可选；非 ADMIN 用户自动过滤为当前用户
     * @return 分页执行记录列表
     */
    @GetMapping("/runs")
    @PreAuthorize("@permissionChecker.check('run:read')")
    public ApiResponse<RunListResponse> listRuns(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Long workflowId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long triggeredBy) {
        return ApiResponse.success(runQueryService.listRuns(page, size, workflowId, status, triggeredBy));
    }

    /**
     * 获取执行详情（含节点执行记录），需要 {@code run:read} 权限。
     *
     * @param runId 工作流执行记录 ID
     * @return 执行详情（含 nodeRuns 列表）
     */
    @GetMapping("/runs/{runId}")
    @PreAuthorize("@permissionChecker.check('run:read')")
    public ApiResponse<RunResponse> getRunDetail(@PathVariable Long runId) {
        return ApiResponse.success(runQueryService.getRunDetail(runId));
    }

    /**
     * 获取节点执行详情，需要 {@code run:read} 权限。
     *
     * @param runId   工作流执行记录 ID
     * @param nodeKey 节点标识（如 {@code researcher} / {@code analyst}）
     * @return 节点执行详情
     */
    @GetMapping("/runs/{runId}/nodes/{nodeKey}")
    @PreAuthorize("@permissionChecker.check('run:read')")
    public ApiResponse<NodeRunResponse> getNodeRunDetail(@PathVariable Long runId,
                                                         @PathVariable String nodeKey) {
        return ApiResponse.success(runQueryService.getNodeRunDetail(runId, nodeKey));
    }

    /**
     * 终止工作流执行，需要 {@code run:terminate} 权限。
     *
     * <p>只有触发者本人或 ADMIN 可以终止执行。只有 PENDING 或 RUNNING 状态的执行可以终止。
     *
     * @param runId 工作流执行记录 ID
     * @return 无数据的成功响应
     */
    @PostMapping("/runs/{runId}/terminate")
    @PreAuthorize("@permissionChecker.check('run:terminate')")
    public ApiResponse<Void> terminateRun(@PathVariable Long runId) {
        Long userId = permissionChecker.getCurrentUserId();
        workflowExecutorService.terminateRun(runId, userId);
        return ApiResponse.success();
    }
}
