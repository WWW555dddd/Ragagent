package org.example.testrag.controller.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 智能体视图对象
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AgentProfileVO {

    private String id;

    /**
     * 展示名称
     */
    private String name;

    /**
     * 描述
     */
    private String description;

    /**
     * 头像预设标识
     */
    private String avatar;

    /**
     * 是否内置：内置智能体不可编辑不可删除
     */
    private Boolean builtin;

    /**
     * 是否激活：全局仅允许一个为 true
     */
    private Boolean active;

    /**
     * 自身已填写、且在当前架构下会被读取的槽位数
     */
    private Integer effectiveSlots;

    /**
     * 已填写但当前架构读不到的槽位数
     */
    private Integer inactiveSlots;

    private Date createTime;

    private Date updateTime;
}
