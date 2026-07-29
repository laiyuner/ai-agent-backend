package com.agentforge.workflow.mapper;

import com.agentforge.workflow.entity.WorkflowNode;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 工作流节点数据访问接口，对应 {@code workflow_node} 表。
 */
public interface WorkflowNodeMapper {

    /**
     * 根据工作流 ID 查询所有节点，按 id 排序。
     *
     * @param workflowId 工作流 ID
     * @return 节点列表，无节点时返回空列表
     */
    List<WorkflowNode> findByWorkflowId(@Param("workflowId") Long workflowId);

    /**
     * 批量插入节点。
     *
     * @param workflowId 工作流 ID
     * @param nodes 节点列表
     * @return 受影响行数
     */
    int batchInsert(@Param("workflowId") Long workflowId,
                    @Param("list") List<WorkflowNode> nodes);

    /**
     * 根据工作流 ID 删除所有节点（用于全量替换）。
     *
     * @param workflowId 工作流 ID
     * @return 受影响行数
     */
    int deleteByWorkflowId(@Param("workflowId") Long workflowId);
}
