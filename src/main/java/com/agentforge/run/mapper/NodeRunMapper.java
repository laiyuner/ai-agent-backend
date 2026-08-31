package com.agentforge.run.mapper;

import com.agentforge.run.entity.NodeRun;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 节点执行记录数据访问接口，对应 {@code node_run} 表。
 */
public interface NodeRunMapper {

    /**
     * 插入一条节点执行记录，写入后主键回填到参数对象的 id 字段。
     *
     * @param nodeRun 节点执行记录实体（id 会被回填）
     * @return 受影响行数
     */
    int insert(NodeRun nodeRun);

    /**
     * 根据主键 ID 查询节点执行记录。
     *
     * @param id 主键 ID
     * @return 节点执行记录实体；不存在时返回 null
     */
    NodeRun findById(@Param("id") Long id);

    /**
     * 根据工作流执行记录 ID 查询其下所有节点执行记录。
     *
     * @param workflowRunId 工作流执行记录 ID
     * @return 节点执行记录列表
     */
    List<NodeRun> findByWorkflowRunId(@Param("workflowRunId") Long workflowRunId);

    /**
     * 更新节点执行记录的状态。
     *
     * @param id 节点执行记录 ID
     * @param status 新状态（PENDING / RUNNING / SUCCESS / FAILED / RETRYING / SKIPPED / TERMINATED）
     * @return 受影响行数
     */
    int updateStatus(@Param("id") Long id,
                     @Param("status") String status);

    /**
     * 更新节点执行开始信息（started_at + status）。
     *
     * @param id 节点执行记录 ID
     * @param status 新状态（通常为 RUNNING）
     * @return 受影响行数
     */
    int updateStartedAt(@Param("id") Long id,
                        @Param("status") String status);

    /**
     * 更新节点执行结果（finished_at + status + output + input_context + tokens_used + tool_calls + error_msg）。
     *
     * <p>注意：{@code inputContext} 参数类型为 {@code Map<String, Object>}，与 {@link NodeRun#getInputContext()}
     * 和 DB 的 JSONB 列类型一致，通过 {@link com.agentforge.common.JsonObjectMapTypeHandler} 序列化。
     * 调用方若持有 String 类型的输入文本，需先包装为 Map（如 {@code Map.of("input", text)}）再传入。
     *
     * @param id 节点执行记录 ID
     * @param status 终态状态（SUCCESS / FAILED / TERMINATED）
     * @param output 节点输出文本
     * @param inputContext 节点输入上下文（Map，通过 JsonObjectMapTypeHandler 序列化为 JSONB）
     * @param tokensUsed token 用量明细
     * @param toolCalls 工具调用记录
     * @param errorMsg 错误信息，成功时可为 null
     * @return 受影响行数
     */
    int updateResult(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("output") String output,
                     @Param("inputContext") Map<String, Object> inputContext,
                     @Param("tokensUsed") Map<String, Object> tokensUsed,
                     @Param("toolCalls") Map<String, Object> toolCalls,
                     @Param("errorMsg") String errorMsg);

    /**
     * 更新节点重试次数和状态。
     *
     * @param id 节点执行记录 ID
     * @param retryCount 已重试次数
     * @param status 新状态（通常为 RETRYING）
     * @return 受影响行数
     */
    int updateRetryCount(@Param("id") Long id,
                         @Param("retryCount") int retryCount,
                         @Param("status") String status);

    /**
     * 将指定工作流执行下所有 PENDING 状态的节点记录批量置为 TERMINATED（收尾清理）。
     *
     * <p>使用场景：工作流被用户终止（协作式终止发生在层间边界）时，后续层的节点
     * 从未开跑、记录停留在 PENDING——若不收尾，审计页会误以为这些节点仍在等待执行。
     * 终止收尾时将其统一标记为 TERMINATED，与 run 级终态保持一致。
     *
     * @param workflowRunId 工作流执行记录 ID
     * @param errorMsg 终止原因（写入 error_msg，如"工作流被终止时未开跑"）
     * @return 受影响行数（即被收尾的 PENDING 节点数）
     */
    int markPendingAsTerminated(@Param("workflowRunId") Long workflowRunId,
                                @Param("errorMsg") String errorMsg);
}
