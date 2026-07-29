package com.agentforge.workflow.mapper;

import com.agentforge.workflow.entity.Workflow;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 工作流数据访问接口，对应 {@code workflow} 表。
 */
public interface WorkflowMapper {

    /**
     * 根据主键 ID 查询工作流。
     *
     * @param id 主键 ID
     * @return 工作流实体；不存在时返回 null
     */
    Workflow findById(@Param("id") Long id);

    /**
     * 分页查询工作流列表，按 owner_id 或 is_public 过滤。
     *
     * @param offset 起始行偏移量（从 0 开始）
     * @param size 每页记录数
     * @param keyword 过滤关键词（按 name 模糊匹配，可为 null）
     * @param ownerId 当前用户 ID
     * @param isAdmin 是否为管理员
     * @return 当前页的工作流列表
     */
    List<Workflow> findByPage(@Param("offset") int offset,
                              @Param("size") int size,
                              @Param("keyword") String keyword,
                              @Param("ownerId") Long ownerId,
                              @Param("isAdmin") boolean isAdmin);

    /**
     * 统计满足条件的工作流总数。
     */
    long count(@Param("keyword") String keyword,
               @Param("ownerId") Long ownerId,
               @Param("isAdmin") boolean isAdmin);

    /**
     * 插入一条工作流记录，写入后主键回填。
     */
    int insert(Workflow workflow);

    /**
     * 更新工作流的可变字段。
     */
    int update(Workflow workflow);

    /**
     * 更新工作流状态（用于发布/归档）。
     *
     * @param id 工作流 ID
     * @param status 新状态（PUBLISHED / ARCHIVED / DRAFT）
     * @param version 新版本号（发布时递增）
     * @return 受影响行数
     */
    int updateStatus(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("version") Integer version);

    /**
     * 根据主键删除工作流。
     * 关联表 workflow_node 和 workflow_edge 通过 ON DELETE CASCADE 自动级联删除。
     */
    int delete(@Param("id") Long id);
}
