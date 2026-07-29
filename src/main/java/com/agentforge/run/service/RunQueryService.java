package com.agentforge.run.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.run.dto.NodeRunResponse;
import com.agentforge.run.dto.RunListResponse;
import com.agentforge.run.dto.RunResponse;
import com.agentforge.run.entity.NodeRun;
import com.agentforge.run.entity.WorkflowRun;
import com.agentforge.run.mapper.NodeRunMapper;
import com.agentforge.run.mapper.WorkflowRunMapper;
import com.agentforge.security.PermissionChecker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;

/**
 * 工作流执行记录查询服务。
 *
 * <p>核心职责：
 * <ul>
 *   <li>{@link #listRuns}：分页查询执行历史</li>
 *   <li>{@link #getRunDetail}：获取执行详情（含 node_runs）</li>
 *   <li>{@link #getNodeRunDetail}：获取节点执行详情</li>
 * </ul>
 *
 * <p>数据可见性：非 ADMIN 用户只能查询自己触发的执行记录，
 * ADMIN 可查询所有记录。可见性过滤在 Mapper 层通过 triggeredBy 参数实现。
 */
@Slf4j
@Service
public class RunQueryService {

    private final WorkflowRunMapper workflowRunMapper;
    private final NodeRunMapper nodeRunMapper;
    private final PermissionChecker permissionChecker;

    /**
     * 构造器注入。
     *
     * @param workflowRunMapper 执行记录 Mapper
     * @param nodeRunMapper     节点执行记录 Mapper
     * @param permissionChecker 权限校验器
     */
    public RunQueryService(WorkflowRunMapper workflowRunMapper,
                           NodeRunMapper nodeRunMapper,
                           PermissionChecker permissionChecker) {
        this.workflowRunMapper = workflowRunMapper;
        this.nodeRunMapper = nodeRunMapper;
        this.permissionChecker = permissionChecker;
    }

    /**
     * 分页查询执行历史。
     *
     * <p>支持按工作流 ID、状态、触发者过滤。非 ADMIN 用户只能查询自己触发的记录。
     *
     * @param page        页码（从 1 开始）
     * @param size        每页记录数
     * @param workflowId  工作流 ID 过滤条件，可为 null
     * @param status      状态过滤条件，可为 null
     * @param triggeredBy 触发者用户 ID 过滤条件，可为 null；非 ADMIN 用户自动过滤为当前用户
     * @return 分页结果
     */
    public RunListResponse listRuns(int page, int size, Long workflowId, String status, Long triggeredBy) {
        // 非 ADMIN 用户只能查询自己的执行记录
        Long effectiveTriggeredBy = triggeredBy;
        if (!permissionChecker.isAdmin()) {
            effectiveTriggeredBy = permissionChecker.getCurrentUserId();
        }

        int offset = (page - 1) * size;

        List<WorkflowRun> runs = workflowRunMapper.findByPage(workflowId, status, effectiveTriggeredBy, offset, size);
        long total = workflowRunMapper.countByPage(workflowId, status, effectiveTriggeredBy);

        List<RunResponse> responses = runs.stream()
                .map(this::toRunResponse)
                .toList();

        RunListResponse response = new RunListResponse();
        response.setItems(responses);
        response.setTotal(total);
        response.setPage(page);
        response.setSize(size);
        return response;
    }

    /**
     * 获取执行详情（含 node_runs）。
     *
     * @param runId 工作流执行记录 ID
     * @return 执行详情（含节点执行记录列表）
     * @throws BusinessException 当执行记录不存在时抛出 {@link ErrorCode#RUN_NOT_FOUND}
     */
    public RunResponse getRunDetail(Long runId) {
        WorkflowRun run = workflowRunMapper.findById(runId);
        if (run == null) {
            throw new BusinessException(ErrorCode.RUN_NOT_FOUND);
        }

        RunResponse response = toRunResponse(run);

        List<NodeRun> nodeRuns = nodeRunMapper.findByWorkflowRunId(runId);
        response.setNodeRuns(nodeRuns.stream()
                .map(this::toNodeRunResponse)
                .toList());

        return response;
    }

    /**
     * 获取节点执行详情。
     *
     * @param runId   工作流执行记录 ID
     * @param nodeKey 节点标识
     * @return 节点执行详情
     * @throws BusinessException 当执行记录或节点执行记录不存在时抛出对应错误码
     */
    public NodeRunResponse getNodeRunDetail(Long runId, String nodeKey) {
        // 先校验执行记录存在
        WorkflowRun run = workflowRunMapper.findById(runId);
        if (run == null) {
            throw new BusinessException(ErrorCode.RUN_NOT_FOUND);
        }

        List<NodeRun> nodeRuns = nodeRunMapper.findByWorkflowRunId(runId);
        NodeRun target = nodeRuns.stream()
                .filter(nr -> nodeKey.equals(nr.getNodeKey()))
                .findFirst()
                .orElse(null);

        if (target == null) {
            throw new BusinessException(ErrorCode.RUN_NOT_FOUND,
                    "节点执行记录不存在：runId=" + runId + ", nodeKey=" + nodeKey);
        }

        return toNodeRunResponse(target);
    }

    // ============ 私有方法 ============

    /**
     * 将 WorkflowRun 实体转换为 RunResponse DTO（不含 nodeRuns）。
     *
     * @param run 工作流执行记录实体
     * @return 响应 DTO
     */
    private RunResponse toRunResponse(WorkflowRun run) {
        RunResponse response = new RunResponse();
        response.setId(run.getId());
        response.setWorkflowId(run.getWorkflowId());
        response.setStatus(run.getStatus());
        response.setInput(run.getInput());
        response.setOutput(run.getOutput());
        response.setTotalTokens(run.getTotalTokens());
        response.setStartedAt(run.getStartedAt());
        response.setFinishedAt(run.getFinishedAt());
        response.setErrorMsg(run.getErrorMsg());
        response.setTriggeredBy(run.getTriggeredBy());
        response.setCreatedAt(run.getCreatedAt());
        response.setDurationMs(calculateDurationMs(run));
        return response;
    }

    /**
     * 将 NodeRun 实体转换为 NodeRunResponse DTO。
     *
     * @param nodeRun 节点执行记录实体
     * @return 响应 DTO
     */
    private NodeRunResponse toNodeRunResponse(NodeRun nodeRun) {
        NodeRunResponse response = new NodeRunResponse();
        response.setId(nodeRun.getId());
        response.setNodeKey(nodeRun.getNodeKey());
        response.setAgentId(nodeRun.getAgentId());
        response.setStatus(nodeRun.getStatus());
        response.setOutput(nodeRun.getOutput());
        response.setInputContext(nodeRun.getInputContext());
        response.setTokensUsed(nodeRun.getTokensUsed());
        response.setToolCalls(nodeRun.getToolCalls());
        response.setRetryCount(nodeRun.getRetryCount());
        response.setStartedAt(nodeRun.getStartedAt());
        response.setFinishedAt(nodeRun.getFinishedAt());
        response.setErrorMsg(nodeRun.getErrorMsg());
        return response;
    }

    /**
     * 计算执行耗时（毫秒）。
     *
     * @param run 工作流执行记录
     * @return 耗时毫秒数；startedAt 或 finishedAt 为 null 时返回 null
     */
    private Long calculateDurationMs(WorkflowRun run) {
        if (run.getStartedAt() == null || run.getFinishedAt() == null) {
            return null;
        }
        return Duration.between(run.getStartedAt(), run.getFinishedAt()).toMillis();
    }
}
