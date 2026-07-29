package com.agentforge.common;

import lombok.Data;

import java.util.List;

/**
 * 分页结果封装，承载分页查询的当前页数据和总数信息。
 *
 * <p>典型字段：items（当前页记录列表）、total（满足条件的总记录数）、
 * page（当前页码）、size（每页记录数）。
 *
 * <p>前端可基于 total 和 size 计算总页数：{@code (total + size - 1) / size}。
 *
 * @param <T> 列表元素类型
 */
@Data
public class PageResult<T> {

    /** 当前页记录列表 */
    private List<T> items;
    /** 满足查询条件的总记录数 */
    private long total;
    /** 当前页码（从 1 开始） */
    private int page;
    /** 每页记录数 */
    private int size;

    /**
     * 工厂方法，构造分页结果。
     *
     * @param items 当前页记录列表
     * @param total 总记录数
     * @param page 当前页码
     * @param size 每页记录数
     * @param <T> 列表元素类型
     * @return 分页结果实例
     */
    public static <T> PageResult<T> of(List<T> items, long total, int page, int size) {
        PageResult<T> result = new PageResult<>();
        result.items = items;
        result.total = total;
        result.page = page;
        result.size = size;
        return result;
    }
}
