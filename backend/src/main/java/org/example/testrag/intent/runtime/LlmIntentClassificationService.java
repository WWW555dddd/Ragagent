package org.example.testrag.intent.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.rag.infra.chat.LLMService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LLM 意图分类器。模型只输出 intentId 和 score，后端负责全部校验。
 */
@Service
@RequiredArgsConstructor
public class LlmIntentClassificationService implements IntentClassificationService {

    private final LLMService llmService;
    private final ObjectMapper objectMapper;

    @Override
    public List<IntentScore> score(String subQuestion, List<IntentCandidate> candidates) {
        if (!StringUtils.hasText(subQuestion) || candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        String prompt = buildPrompt(subQuestion, candidates);
        String raw = llmService.chat(ChatRequest.builder()
                .messages(List.of(
                        ChatMessage.system("你是严谨的意图相关性评分器。只输出 JSON，不输出任何解释。"),
                        ChatMessage.user(prompt)))
                .temperature(0.0)
                .maxTokens(1200)
                .build());
        return parseScores(raw, candidates);
    }

    private String buildPrompt(String subQuestion, List<IntentCandidate> candidates) {
        List<Map<String, Object>> exposed = new ArrayList<>();
        for (IntentCandidate candidate : candidates) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("intentId", candidate.id());
            item.put("name", candidate.intent().getName());
            item.put("path", candidate.fullPath());
            item.put("description", candidate.intent().getDescription());
            item.put("examples", candidate.intent().getExamples());
            exposed.add(item);
        }
        return """
                为下面这个子问题评估每个候选 TOPIC 意图的相关程度。

                规则：
                1. score 必须是 0 到 1 之间的小数。
                2. intentId 必须原样使用候选中提供的值，不得创造新 ID。
                3. 只根据名称、完整路径、描述和示例判断语义相关性。
                4. 不要决定是否检索、不要选择知识库、TopK、工具或回答方式。
                5. 只输出 JSON 数组，格式：
                [{"intentId":"候选ID","score":0.87}]

                候选意图：
                %s

                子问题：
                %s
                """.formatted(toJson(exposed), subQuestion);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new ServiceException("构建意图分类提示词失败: " + e.getMessage());
        }
    }

    private List<IntentScore> parseScores(String raw, List<IntentCandidate> candidates) {
        JsonNode root = readJson(stripCodeFence(raw));
        JsonNode scoresNode = root.isArray() ? root : root.get("scores");
        if (scoresNode == null || !scoresNode.isArray()) {
            throw new ServiceException("意图分类响应缺少 scores 数组");
        }
        Map<String, IntentCandidate> valid = new HashMap<>();
        candidates.forEach(item -> valid.put(item.id(), item));
        Map<String, Double> best = new LinkedHashMap<>();
        for (JsonNode item : scoresNode) {
            String intentId = item.path("intentId").asText("");
            JsonNode scoreNode = item.has("score") ? item.get("score") : item.get("relevance");
            if (!valid.containsKey(intentId) || scoreNode == null || !scoreNode.isNumber()) {
                continue;
            }
            double score = scoreNode.asDouble();
            if (!Double.isFinite(score) || score < 0 || score > 1) {
                continue;
            }
            best.merge(intentId, score, Math::max);
        }
        return best.entrySet().stream()
                .map(entry -> new IntentScore(entry.getKey(), entry.getValue()))
                .toList();
    }

    private JsonNode readJson(String raw) {
        try {
            JsonNode root = objectMapper.readTree(raw);
            if (root == null || (!root.isArray() && !root.isObject())) {
                throw new ServiceException("意图分类响应不是有效 JSON");
            }
            return root;
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("意图分类响应 JSON 非法: " + e.getMessage());
        }
    }

    private String stripCodeFence(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.strip();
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
