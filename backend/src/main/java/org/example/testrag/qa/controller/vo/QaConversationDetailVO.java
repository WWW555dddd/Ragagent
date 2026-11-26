package org.example.testrag.qa.controller.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 对话详情与完整消息。
 */
@Data
@Builder
public class QaConversationDetailVO {

    private String id;

    private String conversationKey;

    private String title;

    private Integer messageCount;

    private String summary;

    private Date lastMessageAt;

    private Date createTime;

    private Date updateTime;

    private List<QaMessageVO> messages;
}
