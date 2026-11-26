package org.example.testrag.qa.controller.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Date;

/**
 * 对话列表项。
 */
@Data
@Builder
public class QaConversationVO {

    private String id;

    private String conversationKey;

    private String title;

    private Integer messageCount;

    private Date lastMessageAt;

    private Date createTime;

    private Date updateTime;
}
