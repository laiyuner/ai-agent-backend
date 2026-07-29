package com.agentforge.run.mapper;

import com.agentforge.run.entity.WorkflowRun;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 工作流执行记录数据访问接口，对应 {@code workflow_run} 表。
 */
public interface WorkflowRunMapper {

    /**
     * 插入一条工作流执行记录，写入后主键回填到参数对象的 id 字段。
     *
     * @param run 工作流执行记录实体（id 会被回填）
     * @return 受影响行数
     */
    int insert(WorkflowRun run);

    /**
     * 根据主键 ID 查询工作流执行记录。
     *
     * @param id 主键 ID
     * @return 工作流执行记录实体；不存在时返回 null
     */
    WorkflowRun findById(@Param("id") Long id);

    /**
     * 分页查询工作流执行记录，支持按工作流 ID、状态、触发者过滤。
     *
     * @param workflowId 工作流 ID过滤条件，可为 null
     * @param status 状态过滤条件，可为 null
     * @param triggeredBy 触发者用户 ID 过滤条件，可为 null
     * @param offset 起始行偏移量（从 0 开始）
     * @param size 每页记录数
     * @return 当前页的工作流执行记录列表
     */
    List<WorkflowRun> findByPage(@Param("workflowId") Long workflowId,
                                 @Param("status") String status,
                                 @Param("triggeredBy") Long triggeredBy,
                                 @Param("offset") int offset,
                                 @Param("size") int size);

    /**
     * 统计满足条件的工作流执行记录总数。
     *
     * @param workflowId 工作流 ID 过滤条件，可为 null
     * @param status 状态过滤条件，可为 null
     * @param triggeredBy 触发者用户 ID 过滤条件，可为 null
     * @return 满足条件的记录总数
     */
    long countByPage(@Param("workflowId") Long workflowId,
                     @Param("status") String status,
                     @Param("triggeredBy") Long triggeredBy);

    /**
     * 更新工作流执行记录的状态。
     *
     * @param id 工作流执行记录 ID
     * @param status 新状态（PENDING / RUNNING / SUCCESS / FAILED / TERMINATED）
     * @return 受影响行数
     */
    int updateStatus(@Param("id") Long id,
                     @Param("status") String status);

    /**
     * 更新工作流最终输出和累计 token 总数。
     *
     * @param id 工作流执行记录 ID
     * @param output 工作流最终输出文本
     * @param totalTokens 累计 token 总数
     * @return 受影响行数
     */
    int updateOutput(@Param("id") Long id,
                     @Param("output") String output,
                     @Param("totalTokens") int totalTokens);

    /**
     * 更新执行结束信息（finished_at + status + error_msg）。
     *
     * @param id 工作流执行记录 ID
     * @param status 终态状态（SUCCESS / FAILED / TERMINATED）
     * @param errorMsg 错误信息，成功时可为 null
     * @return 受影响行数
     */
    int updateFinishedAt(@Param("id") Long id,
                         @Param("status") String status,
                         @Param("errorMsg") String errorMsg);
}
