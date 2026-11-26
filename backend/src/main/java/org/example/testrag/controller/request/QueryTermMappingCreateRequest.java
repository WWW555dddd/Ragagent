package org.example.testrag.controller.request;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 新增关键词映射请求参数
 *
 * <p>matchType / priority / enabled / remark 均可为 null，
 * Service 层会填充默认值（matchType=1、priority=0、enabled=true）。
 */
@Data
@NoArgsConstructor
public class QueryTermMappingCreateRequest {

    /**
     * 所属业务域（选填，便于按业务域分组管理）
     */
    private String domain;

    /**
     * 原始词（必填）
     */
    private String sourceTerm;

    /**
     * 目标词（必填）
     */
    private String targetTerm;

    /**
     * 匹配类型：1 精确匹配 2 前缀匹配 3 正则匹配 4 整词匹配；为 null 时 Service 默认 1
     */
    private Integer matchType;

    /**
     * 优先级：数值越小优先级越高；为 null 时 Service 默认 0
     */
    private Integer priority;

    /**
     * 是否生效；为 null 时 Service 默认 true
     */
    private Boolean enabled;

    /**
     * 备注
     */
    private String remark;
}
