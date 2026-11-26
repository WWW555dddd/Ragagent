package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 单个槽位提示词保存请求，内容留空即恢复回落内置智能体
 */
@Data
public class AgentPromptSaveRequest {

    /**
     * 提示词全文。null / 空串 / 纯空白 → 清空（恢复回落内置智能体）
     */
    private String content;
}
