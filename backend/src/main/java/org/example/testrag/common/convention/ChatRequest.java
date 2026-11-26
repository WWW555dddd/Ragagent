package org.example.testrag.common.convention;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 通用同步对话请求。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChatRequest {

    @Builder.Default
    private List<ChatMessage> messages = new ArrayList<>();

    private Double temperature;

    private Integer maxTokens;
}
