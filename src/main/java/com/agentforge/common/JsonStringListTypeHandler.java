package com.agentforge.common;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;
import org.postgresql.util.PGobject;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * MyBatis TypeHandler：将 PostgreSQL JSONB 列映射为 Java {@code List<String>}。
 *
 * <p>用于处理 {@code mcp_server.args}（命令参数数组）等 JSONB 字段。
 *
 * <p>写入：将 {@code List<String>} 序列化为 JSON 字符串，包装为 PGobject（type=jsonb）后设置到 PreparedStatement。
 * 读取：从 ResultSet 取出 JSON 字符串，反序列化为 {@code List<String>}。
 *
 * <p>使用方式（Mapper XML）：
 * <pre>
 * &lt;result column="args" property="args"
 *        typeHandler="com.agentforge.common.JsonStringListTypeHandler"/&gt;
 * </pre>
 */
@MappedJdbcTypes(JdbcType.OTHER)
@MappedTypes(List.class)
public class JsonStringListTypeHandler extends BaseTypeHandler<List<String>> {

    /** Jackson ObjectMapper，静态共享，线程安全 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /**
     * 写入：将 List<String> 序列化为 JSON 后包装为 PGobject 设置到 PreparedStatement。
     */
    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, List<String> parameter, JdbcType jdbcType)
            throws SQLException {
        PGobject pgo = new PGobject();
        pgo.setType("jsonb");
        try {
            pgo.setValue(OBJECT_MAPPER.writeValueAsString(parameter));
        } catch (Exception e) {
            throw new SQLException("Failed to serialize List<String> to JSONB", e);
        }
        ps.setObject(i, pgo);
    }

    /**
     * 读取：按列名从 ResultSet 取出 JSON 字符串并反序列化为 List<String>。
     */
    @Override
    public List<String> getNullableResult(ResultSet rs, String columnName) throws SQLException {
        String json = rs.getString(columnName);
        return parseJson(json);
    }

    /**
     * 读取：按列索引从 ResultSet 取出 JSON 字符串并反序列化为 List<String>。
     */
    @Override
    public List<String> getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        String json = rs.getString(columnIndex);
        return parseJson(json);
    }

    /**
     * 读取：从 CallableStatement 取出 JSON 字符串并反序列化为 List<String>。
     */
    @Override
    public List<String> getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        String json = cs.getString(columnIndex);
        return parseJson(json);
    }

    /**
     * 将 JSON 字符串反序列化为 List<String>。
     *
     * @param json JSON 字符串，可为 null 或空
     * @return List<String> 实例；输入为 null 或空时返回空 List
     * @throws SQLException 当 JSON 解析失败时
     */
    private List<String> parseJson(String json) throws SQLException {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            throw new SQLException("Failed to deserialize JSONB to List<String>: " + json, e);
        }
    }
}
