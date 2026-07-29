package com.agentforge.run.dto;

import lombok.Data;

import java.util.List;

/**
 * 执行记录分页列表响应 DTO。
 *
 * <p>承载分页查询结果，包含当前页的执行记录列表和总数信息。
 */
@Data
public class RunListResponse {

    /** 当前页的执行记录列表（不含 nodeRuns 详情） */
    private List<RunResponse> items;

    /** 满足查询条件的总记录数 */
    private long total;

    /** 当前页码（从 1 开始） */
    private int page;

    /** 每页记录数 */
    private int size;
}
