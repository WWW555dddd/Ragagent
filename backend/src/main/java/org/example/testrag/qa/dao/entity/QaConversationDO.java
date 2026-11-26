package org.example.testrag.qa.dao.entity;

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
 * 持久化问答会话。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_qa_conversation")
public class QaConversationDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    private String conversationKey;

    private String userId;

    private String username;

    private String title;

    private Integer messageCount;

    private String summary;

    private Integer summaryMessageCount;

    private Date lastMessageAt;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    @TableLogic
    private Integer deleted;
}
