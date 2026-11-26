package org.example.testrag.qa.service.impl;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.core.prompt.AgentPromptResolver;
import org.example.testrag.core.prompt.AgentPromptSlot;
import org.example.testrag.core.prompt.PromptTemplateUtils;
import org.example.testrag.qa.controller.vo.QaConversationDetailVO;
import org.example.testrag.qa.controller.vo.QaMessageVO;
import org.example.testrag.qa.controller.vo.QaReferenceVO;
import org.example.testrag.qa.service.QaConversationService;
import org.example.testrag.qa.service.QaRecommendationService;
import org.example.testrag.rag.infra.chat.LLMService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 只负责推荐问题生成，不进入意图识别和主回答路由。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QaRecommendationServiceImpl implements QaRecommendationService {

    private static final String FALLBACK_PROMPT = """
            根据用户问题、助手回答和参考资料，生成 {count} 个有价值的后续问题。
            只输出 JSON 字符串数组，不含解释。
            用户问题：{question}
            助手回答：{answer}
            参考资料：{chunks}
            """;

    private final QaConversationService conversationService;
    private final AgentPromptResolver agentPromptResolver;
    private final LLMService llmService;
    private final ObjectMapper objectMapper;

    @Override
    public List<String> generate(String conversationId, int count) {
        if (StrUtil.isBlank(conversationId)) {
            throw new ClientException("conversationId 不能为空");
        }
        int limit = Math.min(Math.max(1, count), 8);
        QaConversationDetailVO detail = conversationService.detailByConversationKey(conversationId);
        QaMessageVO assistant = lastByRole(detail.getMessages(), "ASSISTANT");
        QaMessageVO user = lastBefore(detail.getMessages(), assistant);
        if (assistant == null || user == null) {
            return List.of();
        }
        String promptTemplate = resolvePrompt();
        String filled = PromptTemplateUtils.fillSlots(promptTemplate, Map.of(
                "question", StrUtil.nullToEmpty(user.getContent()),
                "answer", StrUtil.nullToEmpty(assistant.getContent()),
                "chunks", formatChunks(assistant.getReferences()),
                "count", String.valueOf(limit)));
        String raw = llmService.chat(ChatRequest.builder()
                .messages(List.of(
                        ChatMessage.system("你是推荐追问生成器，只输出 JSON 字符串数组。"),
                        ChatMessage.user(filled)))
                .temperature(0.3)
                .maxTokens(600)
                .build());
        return parseQuestions(raw, limit);
    }

    private String resolvePrompt() {
        try {
            String configured = agentPromptResolver.resolveAll()
                    .getOrDefault(AgentPromptSlot.RECOMMENDED_QUESTIONS.name(), "");
            if (StrUtil.isNotBlank(configured)) {
                return configured;
            }
        } catch (Exception e) {
            log.warn("读取推荐问题提示词失败", e);
        }
        return FALLBACK_PROMPT;
    }

    private String formatChunks(List<QaReferenceVO> references) {
        if (references == null || references.isEmpty()) {
            return "无";
        }
        StringBuilder builder = new StringBuilder();
        int index = 0;
        for (QaReferenceVO reference : references) {
            builder.append("[资料").append(++index).append("] ")
                    .append(StrUtil.blankToDefault(reference.getDocName(), "未知文档"))
                    .append("：")
                    .append(StrUtil.nullToEmpty(reference.getContent()))
                    .append('\n');
        }
        return builder.toString();
    }

    private List<String> parseQuestions(String raw, int limit) {
        List<String> result = new ArrayList<>();
        String cleaned = stripCodeFence(raw);
        try {
            JsonNode root = objectMapper.readTree(cleaned);
            if (root != null && root.isArray()) {
                for (JsonNode item : root) {
                    String question = item.isTextual()
                            ? item.asText()
                            : item.path("question").asText("");
                    addQuestion(result, question, limit);
                }
            }
        } catch (Exception ignored) {
            // 非 JSON 输出时按行解析。
        }
        if (result.isEmpty()) {
            for (String line : cleaned.split("\\r?\\n")) {
                addQuestion(result, line, limit);
            }
        }
        return List.copyOf(result);
    }

    private void addQuestion(List<String> result, String raw, int limit) {
        if (result.size() >= limit) {
            return;
        }
        String value = StrUtil.nullToEmpty(raw)
                .trim()
                .replaceFirst("^[-*\\d.、)\\s]+", "")
                .trim();
        if (value.length() >= 2
                && value.length() <= 120
                && !result.contains(value)) {
            result.add(value);
        }
    }

    private QaMessageVO lastByRole(List<QaMessageVO> messages, String role) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (role.equals(messages.get(i).getRole())) {
                return messages.get(i);
            }
        }
        return null;
    }

    private QaMessageVO lastBefore(List<QaMessageVO> messages, QaMessageVO message) {
        if (message == null) {
            return null;
        }
        int index = messages.indexOf(message);
        for (int i = index - 1; i >= 0; i--) {
            if ("USER".equals(messages.get(i).getRole())) {
                return messages.get(i);
            }
        }
        return null;
    }

    private String stripCodeFence(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.startsWith("```")) {
            int firstLine = value.indexOf('\n');
            if (firstLine >= 0) {
                value = value.substring(firstLine + 1);
            }
            if (value.endsWith("```")) {
                value = value.substring(0, value.length() - 3);
            }
        }
        return value.strip();
    }
}
