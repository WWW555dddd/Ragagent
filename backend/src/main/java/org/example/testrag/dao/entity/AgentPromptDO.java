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
 * 智能体提示词槽位 DO，对应表 t_agent_prompt
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_agent_prompt")
public class AgentPromptDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 所属智能体 id（t_agent_profile.id）
     */
    private String agentId;

    /**
     * 槽位标识，取值见 AgentPromptSlot 枚举
     */
    private String slotKey;

    /**
     * 提示词全文，NULL 或空串视为未配置并回落内置智能体
     */
    private String content;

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
