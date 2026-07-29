package com.agentforge.workflow.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

/**
 * 工作流 DAG 校验结果 DTO。
 *
 * <p>用于 POST /api/v1/workflows/validate 接口响应。
 */
@Data
@AllArgsConstructor
public class ValidationResult {

    /** 是否校验通过 */
    private Boolean valid;

    /** 错误信息列表（校验失败时返回，空列表表示通过） */
    private List<String> errors;

    /**
     * 构造校验通过的结果。
     *
     * @return valid=true，errors 为空列表
     */
    public static ValidationResult success() {
        return new ValidationResult(true, List.of());
    }

    /**
     * 构造校验失败的结果。
     *
     * @param errors 错误信息列表
     * @return valid=false，errors 为传入的列表
     */
    public static ValidationResult failure(List<String> errors) {
        return new ValidationResult(false, errors);
    }
}
