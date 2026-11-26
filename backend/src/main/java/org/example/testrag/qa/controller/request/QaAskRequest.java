package org.example.testrag.qa.controller.request;

import lombok.Data;

/**
 * 基础问答请求。
 */
@Data
public class QaAskRequest {

    /**
     * 目标知识库对应的向量 collection。
     */
    private String collectionName;

    /**
     * 用户问题。
     */
    private String question;

    /**
     * 可选系统提示词；为空时使用基础问答内置提示词。
     * 后续接入智能体管理后，可由 AgentPromptResolver 提供。
     */
    private String systemPrompt;

    /**
     * 会话 ID，用于读取和写入最近对话记忆；为空时不使用记忆。
     */
    private String conversationId;
}
