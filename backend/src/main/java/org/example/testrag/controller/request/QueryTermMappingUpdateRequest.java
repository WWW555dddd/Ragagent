package org.example.testrag.controller.request;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 更新关键词映射请求参数
 *
 * <p>所有字段均可为 null；null 表示该字段不参与更新，
 * 非 null 时才覆盖原值（部分更新语义）。
 */
@Data
@NoArgsConstructor
public class QueryTermMappingUpdateRequest {

    /**
     * 所属业务域；null 表示不修改
     */
    private String domain;

    /**
     * 原始词；null 表示不修改
     */
    private String sourceTerm;

    /**
     * 目标词；null 表示不修改
     */
    private String targetTerm;

    /**
     * 匹配类型；null 表示不修改
     */
    private Integer matchType;

    /**
     * 优先级；null 表示不修改
     */
    private Integer priority;

    /**
     * 是否生效；null 表示不修改
     */
    private Boolean enabled;

    /**
     * 备注；null 表示不修改
     */
    private String remark;
}
