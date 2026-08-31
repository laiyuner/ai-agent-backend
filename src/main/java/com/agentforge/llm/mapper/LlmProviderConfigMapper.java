package com.agentforge.llm.mapper;

import com.agentforge.llm.entity.LlmProviderConfig;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * LLM 供应商配置数据访问接口，对应 {@code llm_provider_config} 表。
 *
 * <p>提供供应商配置记录的查询、插入、更新操作。
 * 所有方法均使用 {@link Param} 注解绑定 SQL 参数。
 */
public interface LlmProviderConfigMapper {

    /**
     * 根据主键 ID 查询供应商配置。
     *
     * @param id 主键 ID
     * @return 供应商配置实体；不存在时返回 null
     */
    LlmProviderConfig findById(@Param("id") Long id);

    /**
     * 根据供应商标识查询配置，用于按 provider 名称定位配置记录。
     *
     * @param provider 供应商标识（如 zhipu、deepseek、openai）
     * @return 供应商配置实体；不存在时返回 null
     */
    LlmProviderConfig findByProvider(@Param("provider") String provider);

    /**
     * 查询全部供应商配置，按 provider 字母序排列。
     *
     * @return 供应商配置列表
     */
    List<LlmProviderConfig> findAll();

    /**
     * 插入一条供应商配置记录，写入后主键回填到入参对象。
     *
     * @param config 供应商配置实体
     * @return 受影响行数（成功为 1）
     */
    int insert(LlmProviderConfig config);

    /**
     * 根据供应商标识更新配置（API Key、Base URL、启用状态）。
     *
     * @param config 供应商配置实体（需携带 provider 和待更新字段）
     * @return 受影响行数（成功为 1）
     */
    int update(LlmProviderConfig config);

    /**
     * 判断指定供应商标识的配置是否已存在，用于 upsert 逻辑判断。
     *
     * @param provider 供应商标识
     * @return 存在返回 true，否则返回 false
     */
    boolean existsByProvider(@Param("provider") String provider);

    /**
     * 根据供应商标识删除配置记录。
     *
     * <p>删除语义：
     * <ul>
     *   <li>内置供应商（zhipu 等）：删除后回到"未配置"状态，列表仍展示（目录基底），keySource 变为 NONE</li>
     *   <li>自定义供应商：删除后从列表完全消失</li>
     * </ul>
     * 调用前必须校验无 Agent 引用（见 AgentMapper.countByLlmProvider），防止执行链断裂。
     *
     * @param provider 供应商标识
     * @return 受影响行数（成功为 1，记录不存在为 0）
     */
    int deleteByProvider(@Param("provider") String provider);
}
