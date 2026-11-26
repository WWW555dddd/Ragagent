package org.example.testrag.rag.infra.chat;

import org.example.testrag.common.convention.ChatRequest;

/**
 * 文本大模型访问接口。
 */
public interface LLMService {

    String chat(ChatRequest request);
}
