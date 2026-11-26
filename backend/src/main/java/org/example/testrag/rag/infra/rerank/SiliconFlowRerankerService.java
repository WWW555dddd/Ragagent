package org.example.testrag.rag.infra.rerank;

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
import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.config.AiProviderProperties;
import org.example.testrag.config.AiRerankProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * SiliconFlow cross-encoder rerank 客户端。
 */
@Slf4j
@Service
public class SiliconFlowRerankerService implements RerankerService {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final AiProviderProperties providerProperties;
    private final AiRerankProperties rerankProperties;

    public SiliconFlowRerankerService(@Qualifier("syncHttpClient") OkHttpClient httpClient,
                                      ObjectMapper objectMapper,
                                      AiProviderProperties providerProperties,
                                      AiRerankProperties rerankProperties) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.providerProperties = providerProperties;
        this.rerankProperties = rerankProperties;
    }

    @Override
    public List<RerankedChunk> rerank(String query, List<RetrievedChunk> candidates, int topN) {
        if (!StringUtils.hasText(query) || candidates == null || candidates.isEmpty() || topN <= 0) {
            return List.of();
        }
        AiProviderProperties.Provider provider = providerProperties.getSiliconflow();
        if (provider == null
                || !StringUtils.hasText(provider.getUrl())
                || !StringUtils.hasText(provider.getApiKey())) {
            throw new ServiceException("重排模型未配置：请检查 ai.providers.siliconflow");
        }
        if (!StringUtils.hasText(rerankProperties.getModel())) {
            throw new ServiceException("重排模型名未配置：ai.rerank.model");
        }

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", rerankProperties.getModel());
        body.put("query", query);
        body.put("top_n", Math.min(topN, candidates.size()));
        body.put("return_documents", false);
        ArrayNode documents = body.putArray("documents");
        for (RetrievedChunk candidate : candidates) {
            documents.add(candidate.getText() == null ? "" : candidate.getText());
        }

        String endpoint = buildEndpoint(provider);
        Request request = new Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer " + provider.getApiKey())
                .post(RequestBody.create(body.toString(), JSON_MEDIA))
                .build();

        JsonNode root;
        try (Response response = httpClient.newCall(request).execute()) {
            String responseBody = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                log.warn("Rerank 请求失败: status={}, body={}", response.code(), responseBody);
                throw new ServiceException("重排请求失败: HTTP " + response.code());
            }
            root = objectMapper.readTree(responseBody);
        } catch (IOException e) {
            throw new ServiceException("重排请求网络异常: " + e.getMessage());
        }

        if (root == null || !root.isObject()) {
            throw new ServiceException("重排响应不是有效 JSON 对象");
        }
        JsonNode results = root.path("results");
        if (!results.isArray()) {
            throw new ServiceException("重排响应缺少 results");
        }
        if (results.isEmpty()) {
            return List.of();
        }
        List<RerankedChunk> reranked = new ArrayList<>();
        Set<Integer> usedIndexes = new HashSet<>();
        for (JsonNode result : results) {
            int index = result.path("index").asInt(-1);
            if (index < 0 || index >= candidates.size() || !usedIndexes.add(index)) {
                continue;
            }
            JsonNode scoreNode = result.has("relevance_score")
                    ? result.get("relevance_score") : result.get("score");
            if (scoreNode == null || !scoreNode.isNumber()) {
                continue;
            }
            double score = scoreNode.asDouble();
            if (!Double.isFinite(score)) {
                continue;
            }
            RetrievedChunk chunk = candidates.get(index).toBuilder()
                    .score((float) score)
                    .build();
            reranked.add(new RerankedChunk(chunk, score));
        }
        reranked.sort(Comparator.comparingDouble(RerankedChunk::relevanceScore).reversed());
        return reranked.stream().limit(topN).toList();
    }

    private String buildEndpoint(AiProviderProperties.Provider provider) {
        String path = provider.getEndpoints() != null
                && StringUtils.hasText(provider.getEndpoints().getRerank())
                ? provider.getEndpoints().getRerank() : "/v1/rerank";
        return provider.getUrl().replaceAll("/+$", "") + path;
    }
}
