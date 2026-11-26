package org.example.testrag.controller.vo;

import lombok.Data;

import java.util.Date;

/**
 * 关键词映射分页查询出参 VO（不暴露 createBy / updateBy / deleted）
 */
@Data
public class QueryTermMappingVO {

    /**
     * 主键
     */
    private String id;

    /**
     * 所属业务域
     */
    private String domain;

    /**
     * 源词（原词）
     */
    private String sourceTerm;

    /**
     * 目标词（映射后的词）
     */
    private String targetTerm;

    /**
     * 匹配类型：1 精确匹配 2 前缀匹配 3 正则匹配 4 整词匹配
     */
    private Integer matchType;

    /**
     * 优先级：数值越小优先级越高
     */
    private Integer priority;

    /**
     * 是否生效
     */
    private Boolean enabled;

    /**
     * 备注
     */
    private String remark;

    /**
     * 创建时间
     */
    private Date createTime;

    /**
     * 更新时间
     */
    private Date updateTime;
}
