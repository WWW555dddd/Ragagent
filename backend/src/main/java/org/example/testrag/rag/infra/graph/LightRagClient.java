package org.example.testrag.rag.infra.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.config.GraphProperties;
import org.example.testrag.rag.core.graph.GraphFileSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * LightRAG HTTP 适配器。
 *
 * <p>LightRAG 负责实体、关系抽取与图检索；本客户端只做协议转换，不把图数据库驱动引入业务代码。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "rag.graph", name = "type", havingValue = "lightrag")
public class LightRagClient {

    private static final MediaType JSON = MediaType.parse("application/json");

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final GraphProperties properties;

    public LightRagClient(@Qualifier("syncHttpClient") OkHttpClient httpClient,
                          ObjectMapper objectMapper,
                          GraphProperties properties) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * 将文档全文提交给 LightRAG，由其异步抽取实体、关系和描述并写入 Neo4j。
     */
    public void upsertText(String text, String fileSource) {
        if (!StringUtils.hasText(text)) {
            return;
        }
        try {
            Predicate<String> sourceMatcher = filePath -> filePath.equals(fileSource);
            if (!findMatchingDocuments(sourceMatcher).isEmpty()) {
                deleteMatching(sourceMatcher, "file_source=" + fileSource);
            }
            ObjectNode body = objectMapper.createObjectNode();
            body.put("text", text);
            if (StringUtils.hasText(fileSource)) {
                body.put("file_source", fileSource);
            }
            JsonNode response = post("/documents/text", body);
            String status = response == null ? "" : response.path("status").asText("");
            if (StringUtils.hasText(status) && !"success".equalsIgnoreCase(status)) {
                log.warn("LightRAG 文档入队状态异常 file_source={}, status={}", fileSource, status);
            } else {
                log.info("LightRAG 文档已入队，file_source={}", fileSource);
            }
        } catch (Exception e) {
            throw new IllegalStateException("LightRAG 文档写入失败: " + fileSource, e);
        }
    }

    /**
     * 只取图谱上下文，不触发 LightRAG 自行生成最终答案。
     */
    public List<RetrievedChunk> retrieve(String query,
                                         List<String> collectionNames,
                                         int topK) {
        if (!StringUtils.hasText(query)) {
            return List.of();
        }
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("query", query);
            body.put("mode", properties.getLightrag().getQueryMode());
            body.put("only_need_context", true);
            body.put("include_references", true);
            body.put("include_chunk_content", true);
            body.put("enable_rerank", false);
            body.put("top_k", Math.max(1, topK));
            body.put("chunk_top_k", Math.max(1, topK));
            JsonNode response = post("/query", body);
            return parseReferences(response, collectionNames);
        } catch (Exception e) {
            log.warn("LightRAG 图谱检索失败，降级为空结果: {}", e.getMessage());
            return List.of();
        }
    }

    public void deleteByDoc(String docId) {
        if (!StringUtils.hasText(docId)) {
            return;
        }
        deleteMatching(
                filePath -> {
                    GraphFileSource source = GraphFileSource.parse(filePath);
                    return source != null
                            ? docId.equals(source.docId())
                            : filePath.equals(docId) || filePath.contains(docId);
                },
                "docId=" + docId);
    }

    public void deleteByCollection(String collectionName) {
        if (!StringUtils.hasText(collectionName)) {
            return;
        }
        deleteMatching(filePath -> {
            GraphFileSource source = GraphFileSource.parse(filePath);
            return source != null && collectionName.equals(source.collectionName());
        }, "collection=" + collectionName);
    }

    /**
     * 拉取以某个实体为中心的子图；label=* 表示拉取全图。
     */
    public JsonNode fetchGraph(String label, int maxDepth, int maxNodes) {
        try {
            HttpUrl base = HttpUrl.parse(url("/graphs"));
            if (base == null) {
                return null;
            }
            HttpUrl target = base.newBuilder()
                    .addQueryParameter("label",
                            StringUtils.hasText(label) ? label : "*")
                    .addQueryParameter("max_depth",
                            String.valueOf(Math.max(1, maxDepth)))
                    .addQueryParameter("max_nodes",
                            String.valueOf(Math.max(1, maxNodes)))
                    .build();
            return execute(auth(new Request.Builder().url(target).get()));
        } catch (Exception e) {
            log.warn("LightRAG 图谱拉取失败 label={}: {}", label, e.getMessage());
            return null;
        }
    }

    /**
     * 实体标签搜索：关键字为空时取热门实体，否则按关键字模糊搜索。
     */
    public List<String> fetchLabels(String keyword, int limit) {
        try {
            boolean popular = !StringUtils.hasText(keyword);
            HttpUrl base = HttpUrl.parse(url(
                    popular ? "/graph/label/popular" : "/graph/label/search"));
            if (base == null) {
                return List.of();
            }
            HttpUrl.Builder builder = base.newBuilder();
            if (popular) {
                builder.addQueryParameter("limit",
                        String.valueOf(Math.min(Math.max(limit, 10), 1000)));
            } else {
                builder.addQueryParameter("q", keyword)
                        .addQueryParameter("limit",
                                String.valueOf(Math.min(Math.max(limit, 10), 100)));
            }
            JsonNode root = execute(auth(
                    new Request.Builder().url(builder.build()).get()));
            List<String> result = new ArrayList<>();
            if (root != null && root.isArray()) {
                for (JsonNode item : root) {
                    String label = item.isTextual()
                            ? item.asText("")
                            : item.path("label").asText(
                            item.path("name").asText(""));
                    if (StringUtils.hasText(label) && !result.contains(label)) {
                        result.add(label);
                    }
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("LightRAG 实体搜索失败 keyword={}: {}", keyword, e.getMessage());
            return List.of();
        }
    }

    private List<RetrievedChunk> parseReferences(JsonNode root, Collection<String> collections) {
        if (root == null) {
            return List.of();
        }
        Set<String> allowedCollections = collections == null
                ? Set.of()
                : new LinkedHashSet<>(collections);
        List<RetrievedChunk> result = new ArrayList<>();
        JsonNode references = root.path("references");
        if (!references.isArray()) {
            return List.of();
        }

        int rank = 0;
        for (JsonNode reference : references) {
            String filePath = reference.path("file_path").asText("");
            GraphFileSource source = GraphFileSource.parse(filePath);
            if (!allowedCollections.isEmpty()
                    && (source == null || !allowedCollections.contains(source.collectionName()))) {
                continue;
            }
            String referenceId = reference.path("reference_id").asText("");
            JsonNode content = reference.path("content");
            if (content.isArray()) {
                int contentIndex = 0;
                for (JsonNode item : content) {
                    String text = item.asText("");
                    if (StringUtils.hasText(text)) {
                        result.add(toChunk(referenceId, contentIndex++, rank++, text, source, filePath));
                    }
                }
            } else if (content.isTextual() && StringUtils.hasText(content.asText())) {
                result.add(toChunk(referenceId, 0, rank++, content.asText(), source, filePath));
            }
        }
        return result;
    }

    private RetrievedChunk toChunk(String referenceId,
                                   int contentIndex,
                                   int rank,
                                   String text,
                                   GraphFileSource source,
                                   String filePath) {
        String collectionName = source == null ? null : source.collectionName();
        String docId = source == null ? null : source.docId();
        String idPart = StringUtils.hasText(docId) ? docId : filePath;
        return RetrievedChunk.builder()
                .id("graph:" + idPart + ":" + referenceId + ":" + contentIndex)
                .text(text.strip())
                .score(1.0f / (rank + 1))
                .collectionName(collectionName)
                .docId(docId)
                .docName(StringUtils.hasText(docId) ? null : filePath)
                .build();
    }

    private void deleteMatching(Predicate<String> matcher, String logKey) {
        try {
            List<String> docIds = findMatchingDocuments(matcher).stream()
                    .map(GraphDocument::id)
                    .toList();
            if (docIds.isEmpty()) {
                return;
            }
            ObjectNode request = objectMapper.createObjectNode();
            request.set("doc_ids", objectMapper.valueToTree(docIds));
            request.put("delete_file", false);
            request.put("delete_llm_cache", false);
            JsonNode response = execute(auth(new Request.Builder().url(url("/documents/delete_document"))
                    .delete(RequestBody.create(objectMapper.writeValueAsString(request), JSON))));
            String status = response == null ? "" : response.path("status").asText("");
            if ("busy".equalsIgnoreCase(status)) {
                throw new IllegalStateException("LightRAG 图谱维护管道正忙");
            }
            awaitDocumentsRemoved(matcher);
            log.info("LightRAG 已提交图谱文档删除，{}，count={}", logKey, docIds.size());
        } catch (Exception e) {
            throw new IllegalStateException("LightRAG 文档删除失败: " + logKey, e);
        }
    }

    private List<GraphDocument> findMatchingDocuments(Predicate<String> matcher) throws Exception {
        List<GraphDocument> result = new ArrayList<>();
        int page = 1;
        int pageSize = properties.getLightrag().getDocumentPageSize();
        while (true) {
            ObjectNode request = objectMapper.createObjectNode();
            request.put("page", page);
            request.put("page_size", pageSize);
            JsonNode response = post("/documents/paginated", request);
            int found = collectMatchingDocuments(response, matcher, result);
            if (found < pageSize) {
                return result;
            }
            page++;
        }
    }

    private int collectMatchingDocuments(JsonNode response,
                                         Predicate<String> matcher,
                                         List<GraphDocument> target) {
        if (response == null) {
            return 0;
        }
        JsonNode documents = response.path("documents");
        if (documents.isArray()) {
            int count = 0;
            for (JsonNode document : documents) {
                count++;
                String filePath = document.path("file_path").asText("");
                String docId = document.path("id").asText("");
                if (StringUtils.hasText(filePath) && matcher.test(filePath)
                        && StringUtils.hasText(docId)) {
                    target.add(new GraphDocument(docId, filePath));
                }
            }
            return count;
        }

        // 兼容早期 LightRAG 的 {statuses:{PROCESSED:[...]}} 结构。
        JsonNode statuses = response.path("statuses");
        if (!statuses.isObject()) {
            return 0;
        }
        int count = 0;
        for (JsonNode group : statuses) {
            if (!group.isArray()) {
                continue;
            }
            for (JsonNode document : group) {
                count++;
                String filePath = document.path("file_path").asText("");
                String docId = document.path("id").asText("");
                if (StringUtils.hasText(filePath) && matcher.test(filePath)
                        && StringUtils.hasText(docId)) {
                    target.add(new GraphDocument(docId, filePath));
                }
            }
        }
        return count;
    }

    private void awaitDocumentsRemoved(Predicate<String> matcher) throws Exception {
        long deadline = System.currentTimeMillis()
                + properties.getLightrag().getTimeoutSeconds() * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (findMatchingDocuments(matcher).isEmpty()) {
                return;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            }
        }
        throw new IllegalStateException("等待 LightRAG 删除完成超时");
    }

    private JsonNode post(String path, JsonNode body) throws Exception {
        return execute(auth(new Request.Builder().url(url(path))
                .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))));
    }

    private JsonNode execute(Request.Builder builder) throws Exception {
        int timeoutSeconds = properties.getLightrag().getTimeoutSeconds();
        OkHttpClient client = httpClient.newBuilder()
                .callTimeout(Duration.ofSeconds(timeoutSeconds))
                .readTimeout(Duration.ofSeconds(timeoutSeconds))
                .build();
        try (Response response = client.newCall(builder.build()).execute()) {
            String body = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                throw new IllegalStateException(
                        "LightRAG HTTP " + response.code() + (StringUtils.hasText(body)
                                ? ": " + body : ""));
            }
            return StringUtils.hasText(body) ? objectMapper.readTree(body) : null;
        }
    }

    private Request.Builder auth(Request.Builder builder) {
        String apiKey = properties.getLightrag().getApiKey();
        if (StringUtils.hasText(apiKey)) {
            builder.header("X-API-Key", apiKey);
        }
        return builder;
    }

    private String url(String path) {
        return properties.getLightrag().getBaseUrl().replaceAll("/+$", "") + path;
    }

    private record GraphDocument(String id, String filePath) {
    }
}
