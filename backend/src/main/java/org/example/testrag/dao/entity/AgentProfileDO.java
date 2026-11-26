package org.example.testrag.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 智能体档案 DO，对应表 t_agent_profile
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_agent_profile")
public class AgentProfileDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 展示名称，全局唯一
     */
    private String name;

    /**
     * 描述
     */
    private String description;

    /**
     * 头像预设标识，取值由前端预设表定义
     */
    private String avatar;

    /**
     * 是否内置：1 内置（不可编辑删除） 0 用户创建
     */
    private Integer builtin;

    /**
     * 是否激活：1 激活（全局唯一） 0 未激活
     */
    private Integer active;

    /**
     * 创建人（自动填充）
     */
    @TableField(fill = FieldFill.INSERT)
    private String createBy;

    /**
     * 更新人（自动填充）
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updateBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    /**
     * 逻辑删除标记：0 未删除 1 已删除
     */
    @TableLogic
    private Integer deleted;
}
