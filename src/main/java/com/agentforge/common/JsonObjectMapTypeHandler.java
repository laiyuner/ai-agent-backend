package com.agentforge.common;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.postgresql.util.PGobject;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

/**
 * MyBatis TypeHandler：将 PostgreSQL JSONB 列映射为 Java {@code Map<String, Object>}。
 *
 * <p>用于处理 {@code agent.llm_params}（LLM 调用参数）等 JSONB 字段，
 * 这些字段的值类型可能为数字（temperature=0.7）、字符串（mode="chat"）、布尔等，
 * 因此使用 {@code Map<String, Object>} 而非 {@code Map<String, String>}。
 *
 * <p>与 {@link JsonStringMapTypeHandler} 的区别：
 * <ul>
 *   <li>{@link JsonStringMapTypeHandler}：值固定为字符串（如 env_vars={"API_KEY":"xxx"}）</li>
 *   <li>本类：值为混合类型（如 llm_params={"temperature":0.7,"max_tokens":2000}）</li>
 * </ul>
 *
 * <p>写入：将 {@code Map<String, Object>} 序列化为 JSON 字符串，包装为 PGobject（type=jsonb）后设置到 PreparedStatement。
 * 读取：从 ResultSet 取出 JSON 字符串，反序列化为 {@code Map<String, Object>}。
 *
 * <p>使用方式（Mapper XML）：
 * <pre>
 * &lt;result column="llm_params" property="llmParams"
 *        typeHandler="com.agentforge.common.JsonObjectMapTypeHandler"/&gt;
 * </pre>
 */
@MappedJdbcTypes(JdbcType.OTHER)
public class JsonObjectMapTypeHandler extends BaseTypeHandler<Map<String, Object>> {

    /** Jackson ObjectMapper，静态共享，线程安全 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /**
     * 写入：将 Map<String, Object> 序列化为 JSON 后包装为 PGobject 设置到 PreparedStatement。
     */
    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, Map<String, Object> parameter, JdbcType jdbcType)
            throws SQLException {
        PGobject pgo = new PGobject();
        pgo.setType("jsonb");
        try {
            pgo.setValue(OBJECT_MAPPER.writeValueAsString(parameter));
        } catch (Exception e) {
            throw new SQLException("Failed to serialize Map<String,Object> to JSONB", e);
        }
        ps.setObject(i, pgo);
    }

    /**
     * 读取：按列名从 ResultSet 取出 JSON 字符串并反序列化为 Map<String, Object>。
     */
    @Override
    public Map<String, Object> getNullableResult(ResultSet rs, String columnName) throws SQLException {
        String json = rs.getString(columnName);
        return parseJson(json);
    }

    /**
     * 读取：按列索引从 ResultSet 取出 JSON 字符串并反序列化为 Map<String, Object>。
     */
    @Override
    public Map<String, Object> getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        String json = rs.getString(columnIndex);
        return parseJson(json);
    }

    /**
     * 读取：从 CallableStatement 取出 JSON 字符串并反序列化为 Map<String, Object>。
     */
    @Override
    public Map<String, Object> getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        String json = cs.getString(columnIndex);
        return parseJson(json);
    }

    /**
     * 将 JSON 字符串反序列化为 Map<String, Object>。
     *
     * @param json JSON 字符串，可为 null 或空
     * @return Map<String, Object> 实例；输入为 null 或空时返回空 Map
     * @throws SQLException 当 JSON 解析失败时
     */
    private Map<String, Object> parseJson(String json) throws SQLException {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            throw new SQLException("Failed to deserialize JSONB to Map<String,Object>: " + json, e);
        }
    }
}
