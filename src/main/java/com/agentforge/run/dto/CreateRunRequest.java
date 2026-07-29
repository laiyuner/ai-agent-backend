package com.agentforge.run.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 触发工作流执行请求 DTO。
 *
 * <p>用于 POST /api/v1/workflows/{id}/runs 接口。
 * 必须提供 input 作为工作流的初始输入文本。
 */
@Data
public class CreateRunRequest {

    /** 工作流输入文本，必填 */
    @NotBlank(message = "输入内容不能为空")
    private String input;
}
