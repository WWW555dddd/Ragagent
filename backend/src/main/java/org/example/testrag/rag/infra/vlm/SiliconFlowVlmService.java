package org.example.testrag.rag.infra.vlm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.config.AiProviderProperties;
import org.example.testrag.config.AiVlmProperties;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Base64;

/**
 * SiliconFlow VLM 实现：OpenAI 兼容多模态协议，图片以 base64 data URL 内联
 * <p>
 * 入库期单次同步调用，无 fallback；提供方凭证复用 {@code ai.providers.siliconflow}
 */
@Slf4j
@Service
public class SiliconFlowVlmService implements VlmService {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final AiProviderProperties providerProperties;
    private final AiVlmProperties vlmProperties;

    public SiliconFlowVlmService(@Qualifier("syncHttpClient") OkHttpClient httpClient,
                                 ObjectMapper objectMapper,
                                 AiProviderProperties providerProperties,
                                 AiVlmProperties vlmProperties) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.providerProperties = providerProperties;
        this.vlmProperties = vlmProperties;
    }

    @Override
    public String describeImage(byte[] imageBytes, String mime, String prompt, Integer maxOutputTokens) {
        if (imageBytes == null || imageBytes.length == 0) {
            throw new ServiceException("VLM 图生文输入图片字节为空");
        }
        AiProviderProperties.Provider provider = providerProperties.getSiliconflow();
        if (provider == null || provider.getApiKey() == null || provider.getApiKey().isBlank()) {
            throw new ServiceException("VLM 未配置：请检查 ai.providers.siliconflow.api-key");
        }

        String url = provider.getUrl()
                + (provider.getEndpoints() == null || provider.getEndpoints().getChat() == null
                ? "/v1/chat/completions" : provider.getEndpoints().getChat());
        ObjectNode body = buildMultimodalBody(prompt, imageBytes, mime, maxOutputTokens);

        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + provider.getApiKey())
                .post(RequestBody.create(body.toString(), JSON_MEDIA))
                .build();

        JsonNode root;
        try (Response response = httpClient.newCall(request).execute()) {
            String respBody = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                log.warn("VLM 请求失败: status={}, body={}", response.code(), respBody);
                throw new ServiceException("VLM 请求失败: HTTP " + response.code() + " body=" + respBody);
            }
            try {
                root = objectMapper.readTree(respBody);
            } catch (IOException e) {
                throw new ServiceException("VLM 响应非 JSON: " + respBody);
            }
        } catch (IOException e) {
            throw new ServiceException("VLM 请求网络异常: " + e.getMessage());
        }

        return extractContent(root);
    }

    /**
     * 构造多模态请求体：content 为数组，图片以 base64 data url 内联
     */
    private ObjectNode buildMultimodalBody(String prompt, byte[] image, String mime, Integer maxOutputTokens) {
        String effectiveMime = (mime == null || mime.isBlank()) ? "image/png" : mime;
        String dataUrl = "data:" + effectiveMime + ";base64," + Base64.getEncoder().encodeToString(image);

        ObjectNode textPart = objectMapper.createObjectNode();
        textPart.put("type", "text");
        textPart.put("text", prompt);

        ObjectNode imageUrl = objectMapper.createObjectNode();
        imageUrl.put("url", dataUrl);
        ObjectNode imagePart = objectMapper.createObjectNode();
        imagePart.put("type", "image_url");
        imagePart.set("image_url", imageUrl);

        ArrayNode content = objectMapper.createArrayNode();
        content.add(textPart);
        content.add(imagePart);

        ObjectNode userMsg = objectMapper.createObjectNode();
        userMsg.put("role", "user");
        userMsg.set("content", content);

        ArrayNode messages = objectMapper.createArrayNode();
        messages.add(userMsg);

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", vlmProperties.getModel());
        body.set("messages", messages);
        if (maxOutputTokens != null && maxOutputTokens > 0) {
            body.put("max_tokens", maxOutputTokens);
        }
        return body;
    }

    /**
     * 抽取 OpenAI 兼容响应的 choices[0].message.content
     */
    private String extractContent(JsonNode root) {
        JsonNode choices = root == null ? null : root.get("choices");
        if (choices == null || !choices.isArray() || choices.isEmpty()) {
            throw new ServiceException("VLM 响应缺少 choices: " + root);
        }
        JsonNode content = choices.get(0).path("message").path("content");
        return content.isMissingNode() || content.isNull() ? "" : content.asText("");
    }
}
