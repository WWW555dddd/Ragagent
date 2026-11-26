package org.example.testrag.rag.infra.embedding;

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
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.config.AiEmbeddingProperties;
import org.example.testrag.config.AiProviderProperties;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * OpenAI 兼容协议 EmbeddingClient 抽象基类
 * <p>
 * 封装 {@code /v1/embeddings} 协议的通用逻辑，子类只需提供 provider 与覆写钩子方法；
 * 蓝图用 Gson，testrag 无此依赖，统一改用项目已在用的 Jackson（行为等价）
 */
@Slf4j
public abstract class AbstractOpenAIStyleEmbeddingClient implements EmbeddingClient {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    protected final OkHttpClient httpClient;
    protected final ObjectMapper objectMapper;

    protected AbstractOpenAIStyleEmbeddingClient(OkHttpClient httpClient, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    // ==================== 子类钩子方法 ====================

    /**
     * 是否要求提供商配置 API Key，默认 true
     */
    protected boolean requiresApiKey() {
        return true;
    }

    /**
     * 子类可覆写此方法添加提供商特有的请求体字段
     * 默认实现：添加 encoding_format=float
     */
    protected void customizeRequestBody(ObjectNode body, AiEmbeddingProperties.Candidate candidate) {
        body.put("encoding_format", "float");
    }

    /**
     * 单次请求最大批量大小，0 表示不限制
     */
    protected int maxBatchSize() {
        return 0;
    }

    // ==================== 接口实现 ====================

    @Override
    public List<Float> embed(String text, AiEmbeddingProperties.Candidate candidate,
                             AiProviderProperties.Provider provider) {
        List<List<Float>> result = doEmbed(List.of(text), candidate, provider);
        return result.get(0);
    }

    @Override
    public List<List<Float>> embedBatch(List<String> texts, AiEmbeddingProperties.Candidate candidate,
                                        AiProviderProperties.Provider provider) {
        if (texts == null || texts.isEmpty()) {
            return Collections.emptyList();
        }
        int batch = maxBatchSize();
        if (batch <= 0 || texts.size() <= batch) {
            return doEmbed(texts, candidate, provider);
        }

        // 分片后按下标回填，避免上游把结果按「分片内顺序」当「全局顺序」用
        List<List<Float>> results = new ArrayList<>(Collections.nCopies(texts.size(), null));
        for (int i = 0, n = texts.size(); i < n; i += batch) {
            int end = Math.min(i + batch, n);
            List<List<Float>> part = doEmbed(texts.subList(i, end), candidate, provider);
            for (int k = 0; k < part.size(); k++) {
                results.set(i + k, part.get(k));
            }
        }
        return results;
    }

    // ==================== 模板方法：核心请求逻辑 ====================

    /**
     * 构建请求、发送 HTTP、解析 OpenAI 格式响应
     */
    protected List<List<Float>> doEmbed(List<String> texts, AiEmbeddingProperties.Candidate candidate,
                                        AiProviderProperties.Provider provider) {
        if (provider == null) {
            throw new ServiceException(provider() + " embedding 提供方配置缺失");
        }
        if (requiresApiKey() && (provider.getApiKey() == null || provider.getApiKey().isBlank())) {
            throw new ServiceException(provider() + " embedding 未配置 api-key");
        }
        if (candidate == null || candidate.getModel() == null || candidate.getModel().isBlank()) {
            throw new ServiceException(provider() + " embedding 模型名为空");
        }

        String url = buildUrl(provider);

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", candidate.getModel());
        ArrayNode inputArray = body.putArray("input");
        for (String text : texts) {
            inputArray.add(text);
        }
        if (candidate.getDimension() != null && candidate.getDimension() > 0) {
            body.put("dimensions", candidate.getDimension());
        }
        customizeRequestBody(body, candidate);

        Request.Builder requestBuilder = new Request.Builder()
                .url(url)
                .post(RequestBody.create(body.toString(), JSON_MEDIA));
        if (requiresApiKey()) {
            requestBuilder.addHeader("Authorization", "Bearer " + provider.getApiKey());
        }

        JsonNode json;
        try (Response response = httpClient.newCall(requestBuilder.build()).execute()) {
            String respBody = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                log.warn("{} embedding 请求失败: status={}, body={}", provider(), response.code(), respBody);
                throw new ServiceException(provider() + " embedding 请求失败: HTTP " + response.code());
            }
            try {
                json = objectMapper.readTree(respBody);
            } catch (IOException e) {
                throw new ServiceException(provider() + " embedding 响应非 JSON: " + respBody);
            }
        } catch (IOException e) {
            throw new ServiceException(provider() + " embedding 请求网络异常: " + e.getMessage());
        }

        if (json.has("error")) {
            throw new ServiceException(provider() + " embedding 错误: " + json.get("error"));
        }

        JsonNode data = json.get("data");
        if (data == null || !data.isArray() || data.isEmpty()) {
            throw new ServiceException(provider() + " embedding 响应中缺少 data 数组: " + json);
        }

        List<List<Float>> results = new ArrayList<>(data.size());
        for (JsonNode el : data) {
            JsonNode emb = el.get("embedding");
            if (emb == null || !emb.isArray() || emb.isEmpty()) {
                throw new ServiceException(provider() + " embedding 响应中缺少 embedding 字段");
            }
            List<Float> vector = new ArrayList<>(emb.size());
            for (JsonNode v : emb) {
                vector.add(v.floatValue());
            }
            results.add(vector);
        }
        return results;
    }

    /**
     * 拼接端点：优先取提供方配置的 embedding 路径，缺省回落 {@code /v1/embeddings}
     */
    private String buildUrl(AiProviderProperties.Provider provider) {
        String base = provider.getUrl() == null ? "" : provider.getUrl();
        String path = (provider.getEndpoints() == null || provider.getEndpoints().getEmbedding() == null)
                ? "/v1/embeddings"
                : provider.getEndpoints().getEmbedding();
        return base + path;
    }
}
