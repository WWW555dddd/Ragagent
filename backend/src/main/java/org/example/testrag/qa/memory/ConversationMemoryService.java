package org.example.testrag.qa.memory;

import org.example.testrag.common.convention.ChatMessage;

import java.util.List;

/**
 * 会话记忆读写接口。
 */
public interface ConversationMemoryService {

    List<ChatMessage> load(String conversationId, int maxMessages);

    void append(String conversationId, String question, String answer);
}
