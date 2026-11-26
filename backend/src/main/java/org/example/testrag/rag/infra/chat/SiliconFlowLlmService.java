package org.example.testrag.rag.infra.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.config.AiChatProperties;
import org.example.testrag.config.AiProviderProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.List;

/**
 * SiliconFlow OpenAI 兼容文本生成客户端。
 */
@Slf4j
@Service
public class SiliconFlowLlmService implements LLMService {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final AiProviderProperties providerProperties;
    private final AiChatProperties chatProperties;

    public SiliconFlowLlmService(@Qualifier("syncHttpClient") OkHttpClient httpClient,
                                 ObjectMapper objectMapper,
                                 AiProviderProperties providerProperties,
                                 AiChatProperties chatProperties) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.providerProperties = providerProperties;
        this.chatProperties = chatProperties;
    }

    @Override
    public String chat(ChatRequest request) {
        if (request == null || request.getMessages() == null || request.getMessages().isEmpty()) {
            throw new ServiceException("LLM 请求消息不能为空");
        }
        AiProviderProperties.Provider provider = providerProperties.getSiliconflow();
        if (provider == null
                || !StringUtils.hasText(provider.getUrl())
                || !StringUtils.hasText(provider.getApiKey())) {
            throw new ServiceException("LLM 未配置：请检查 ai.providers.siliconflow");
        }
        if (!StringUtils.hasText(chatProperties.getModel())) {
            throw new ServiceException("LLM 模型名未配置：ai.chat.model");
        }

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", chatProperties.getModel());
        ArrayNode messages = body.putArray("messages");
        for (ChatMessage message : request.getMessages()) {
            ObjectNode item = messages.addObject();
            item.put("role", roleName(message.getRole()));
            item.put("content", message.getContent() == null ? "" : message.getContent());
        }
        Double temperature = request.getTemperature() == null
                ? chatProperties.getTemperature() : request.getTemperature();
        Integer maxTokens = request.getMaxTokens() == null
                ? chatProperties.getMaxTokens() : request.getMaxTokens();
        if (temperature != null) {
            body.put("temperature", temperature);
        }
        if (maxTokens != null && maxTokens > 0) {
            body.put("max_tokens", maxTokens);
        }

        String endpoint = buildEndpoint(provider);
        Request httpRequest = new Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer " + provider.getApiKey())
                .post(RequestBody.create(body.toString(), JSON_MEDIA))
                .build();

        JsonNode root;
        try (Response response = httpClient.newCall(httpRequest).execute()) {
            String responseBody = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                log.warn("LLM 请求失败: status={}, body={}", response.code(), responseBody);
                throw new ServiceException("LLM 请求失败: HTTP " + response.code());
            }
            root = objectMapper.readTree(responseBody);
        } catch (IOException e) {
            throw new ServiceException("LLM 请求网络异常: " + e.getMessage());
        }

        if (root == null || !root.isObject()) {
            throw new ServiceException("LLM 响应不是有效 JSON 对象");
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new ServiceException("LLM 响应缺少 choices");
        }
        JsonNode content = choices.get(0).path("message").path("content");
        String answer = content.isTextual() ? content.asText() : extractTextParts(content);
        if (!StringUtils.hasText(answer)) {
            throw new ServiceException("LLM 返回空回答");
        }
        return answer.trim();
    }

    private String buildEndpoint(AiProviderProperties.Provider provider) {
        String path = provider.getEndpoints() != null
                && StringUtils.hasText(provider.getEndpoints().getChat())
                ? provider.getEndpoints().getChat() : "/v1/chat/completions";
        return provider.getUrl().replaceAll("/+$", "") + path;
    }

    private String roleName(ChatMessage.Role role) {
        if (role == null) {
            return "user";
        }
        return switch (role) {
            case SYSTEM -> "system";
            case USER -> "user";
            case ASSISTANT -> "assistant";
        };
    }

    private String extractTextParts(JsonNode content) {
        if (content == null || !content.isArray()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (JsonNode part : content) {
            String text = part.path("text").asText("");
            if (!text.isEmpty()) {
                if (!builder.isEmpty()) {
                    builder.append('\n');
                }
                builder.append(text);
            }
        }
        return builder.toString();
    }
}
