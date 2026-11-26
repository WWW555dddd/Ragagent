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
 * 关键词映射 DO，对应表 t_query_term_mapping
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_query_term_mapping")
public class QueryTermMappingDO {

    @TableId(type = IdType.ASSIGN_ID)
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
     * 是否生效：1 生效 0 禁用
     */
    private Integer enabled;

    /**
     * 备注
     */
    private String remark;

    /**
     * 创建人
     */
    @TableField(fill = FieldFill.INSERT)
    private String createBy;

    /**
     * 更新人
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
