package com.agentforge.workflow.mapper;

import com.agentforge.workflow.entity.WorkflowEdge;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 工作流边数据访问接口，对应 {@code workflow_edge} 表。
 */
public interface WorkflowEdgeMapper {

    /**
     * 根据工作流 ID 查询所有边，按 id 排序。
     *
     * @param workflowId 工作流 ID
     * @return 边列表，无边时返回空列表
     */
    List<WorkflowEdge> findByWorkflowId(@Param("workflowId") Long workflowId);

    /**
     * 批量插入边。
     *
     * @param workflowId 工作流 ID
     * @param edges 边列表
     * @return 受影响行数
     */
    int batchInsert(@Param("workflowId") Long workflowId,
                    @Param("list") List<WorkflowEdge> edges);

    /**
     * 根据工作流 ID 删除所有边（用于全量替换）。
     *
     * @param workflowId 工作流 ID
     * @return 受影响行数
     */
    int deleteByWorkflowId(@Param("workflowId") Long workflowId);
}
