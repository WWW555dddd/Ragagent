# 阶段 6.3 嵌入 + pgvector 向量写入层 —— 复刻执行提示词（testrag ← ragent）

> 目标：在 `E:\IdeaProjects\testrag\backend`（单 module，包根 `org.example.testrag`）复刻
> ragent（包根 `com.nageoffer.ai.ragent`）的**嵌入（embedding）+ 向量写入**两段能力，并把 6.2 产出的
> `EmbeddedChunk` 接到真实的 pgvector 存储上。
> 蓝本目录：
> - 嵌入：`ragent/infra-ai/src/main/java/com/nageoffer/ai/ragent/infra/embedding/`
> - 向量写入：`ragent/bootstrap/src/main/java/com/nageoffer/ai/ragent/rag/core/vector/`
> - 摄取端口：`ragent/bootstrap/src/main/java/com/nageoffer/ai/ragent/core/ingest/`
> 前置：**6.1 解析器框架、6.2 分块层已落地**（6.2 已交付 `core.chunk.model.EmbeddedChunk`，本阶段迎来它的第一个调用方）。

---

## 0. 硬约束（沿用项目既有约定，必须逐条遵守）

1. **不简化**：批量分片、维度逐条校验、元数据序列化、先删后建（upsert 语义）、幂等建索引、空集合短路等守卫逻辑 100% 保留，注释中的设计理由一并保留。
2. **永久忽略 `@LogRecord` 与 `bizChangeLogContext`**（本层蓝本本来就没有，不要自行加）。
3. 蓝图文件头部的 Apache License 块**一律删除**，文件直接以 `package` 开头（与 testrag 现有风格一致）。
4. 包名 / 异常映射：
   - `com.nageoffer.ai.ragent.infra.embedding.*` → `org.example.testrag.rag.infra.embedding.*`（与 6.1 的 `rag.infra.vlm` 同层）
   - `com.nageoffer.ai.ragent.rag.core.vector.*` → `org.example.testrag.rag.core.vector.*`
   - `com.nageoffer.ai.ragent.core.ingest.*` → `org.example.testrag.core.ingest.*`
   - `com.nageoffer.ai.ragent.framework.exception.ServiceException` → `org.example.testrag.common.convention.exception.ServiceException`
5. **不引入新的 model 路由子系统**：蓝本的嵌入服务走 `infra.model`（`ModelSelector` / `ModelRoutingExecutor` / `ModelHealthStore` / `ModelTarget` / `AIModelProperties` 档位机制）一整套骨架。testrag 已在 6.1e 确立了**「直接读 `AiProviderProperties` 凭证 + `Ai*Properties` 候选」**的既有模式（见 `SiliconFlowVlmService`），且 testrag 尚无 chat / rerank，故本阶段**只复刻嵌入语义、不搬路由器**（见 §2 决策 D5）。
6. **不新增 pom 依赖**：蓝图嵌入客户端用 Gson，testrag 无 Gson；本阶段统一改用**项目已在用的 Jackson**（`spring-boot-starter-web` 自带 `jackson-databind`）。`JdbcTemplate` 由 `mybatis-plus-spring-boot3-starter` 传递引入的 `spring-boot-starter-jdbc` 提供，无需新增。**pom.xml 不改**。
7. **application.yml 不改**：`rag.vector.type=pg`、`rag.default.dimension=1536`、`ai.embedding.*`、`ai.providers.siliconflow.endpoints.embedding=/v1/embeddings` **均已存在**，本阶段只新增一个绑定类去读 `rag.default`。
8. 本层**不接 Controller**：`ChunkIndexWriter` / `VectorChunkSink` / `ChunkEmbeddingService` 的调用方 `DefaultIngestionKernel`、`IngestionSpec`、`ChunkerNode` 属 **6.4（摄取内核）**，本阶段只交付可独立编译、可被 6.4 直接注入的端口与实现。

---

## 1. 这一层在做什么（先理解再写代码）

两段独立能力，合起来构成「块 → 向量 → 向量库」的写入链路：

```
【嵌入】文本 → 浮点向量
EmbeddingService.embedBatch(texts, modelId)
  └─ EmbeddingServiceImpl：按 modelId 从 ai.embedding.candidates 解析候选（模型名/维度/提供方）
        → 按提供方 id 取 ai.providers.* 凭证
        → 派发给 EmbeddingClient（OpenAI 兼容 /v1/embeddings）
             AbstractOpenAIStyleEmbeddingClient.doEmbed：
               model = candidate.model，dimensions = candidate.dimension，
               input = [texts...]，encoding_format=float；
               按 maxBatchSize 分片后逐片 POST，结果按下标回填（顺序严格对齐入参）

【向量化 + 落库】
ChunkEmbeddingService.embed(List<Chunk>, VectorTarget) → List<EmbeddedChunk>
  └─ 逐条校验 row.size() == target.dimension()，不符即抛 ServiceException（不把错误漂到向量库类型转换）

ChunkIndexWriter.replaceDocument(target, doc, chunks)
  └─ 事务内扇出到全部 ChunkSink
        └─ VectorChunkSink：deleteDocumentVectors(先删) → indexDocumentChunks(后建)  ⚠ 顺序即 upsert 语义
             └─ PgVectorStoreService（jdbcTemplate.batchUpdate 写 t_knowledge_vector）
```

四条不可违背的不变量（代码里已有注释，复刻时不要"优化"掉）：

1. **向量结果条数与入参严格一一对应**顺序一致；条数不符 / 某行缺失 / 维度不符 → `ServiceException`（`ChunkEmbeddingService`）。
2. **维度是部署级硬约束**：`VectorTarget.dimension` 来自 `rag.default.dimension`，与建表 `vector(1536)` 列宽必须一致；模型输出维度 ≠ 该值直接失败。
3. **`VectorTarget` 的 `embeddingModel` 不允许为空白**——嵌入模型是知识库级约束性配置，禁止回落到系统默认（构造期即抛 `IllegalArgumentException`）。
4. **结构化元数据只走唯一序列化点** `ChunkMetadata.toMap()`；文档级键 `doc_id` / `chunk_index` 由 `PgVectorStoreService` 自己在写库时补，不塞进块的内在属性。

另外，**幂等**是 `PgVectorStoreAdmin` 的核心：`ensureVectorSpace` 先查 `pg_indexes` 再建 HNSW 索引；`dropVectorSpace` 只删共享表里属于该 collection 的残留行，不动共享索引。

---

## 2. 决策 D5 / D6

### D5 = A：嵌入层不搬 ragent 的 model 路由骨架

- 蓝本 `RoutingEmbeddingService` 依赖 `ModelSelector`（档位/priority 排序 + `ModelHealthStore` 健康剔除）、
  `ModelRoutingExecutor`（多候选故障转移）、`ModelTarget` / `AIModelProperties`（providers + chat/embedding/rerank/vlm 分组）。
  这是一整块**跨能力共用**的基础设施，服务于「多提供方 + 多候选 + 自动降级」的在线 chat 场景。
- testrag 现状：**无 chat / rerank 调用方**，`ai.embedding` 只有 1 个候选，且 6.1e 已确立
  「`AiProviderProperties` 直读凭证 + `Ai*Properties` 直读候选」的写法（`SiliconFlowVlmService`）。
- **本阶段决定**：新增 `EmbeddingServiceImpl`（等价物），只做
  **modelId → 候选解析 → 提供方凭证解析 → 派发给客户端** 三步，不引入健康存储与档位。
  保留的语义：显式 `modelId` 必填并强校验（`resolveCandidate` 不存在即抛错）、
  `dimension()` 暴露默认候选维度、批量分片与顺序回填。
- 代价（接受）：缺「多候选自动降级」。当前单候选下该能力为空转；待未来接入 chat 时再单独评估是否补齐路由器。

### D6 = A：HNSW 索引名与蓝本表结构对齐，落在同一套建索引代码上

- 蓝本 `schema_pg.sql` 建了 `idx_kv_embedding`，而 `PgVectorStoreAdmin.ensureVectorSpace` 检查并创建的是
  `idx_kv_embedding_hnsw`——**两个不同名字**，会导致同一列上出现两条 HNSW 索引。
- **本阶段决定**：`db/t_knowledge_vector.sql` 里 HNSW 索引**直接命名为 `idx_kv_embedding_hnsw`**，
  与 `PgVectorStoreAdmin` 的检查名一致 → 手动建表后 `ensureVectorSpace` 幂等跳过，不再重复建索引。
  （`collection_name` 普通索引 + `metadata` GIN 索引照建。）

---

## 3. 文件清单与批次（15 新建 + 1 删除；路径相对 `src/main/java/`）

| 批次 | 文件 | 依赖 |
|---|---|---|
| **6.3a 嵌入（5）** | `rag/infra/embedding/EmbeddingClient.java`、`AbstractOpenAIStyleEmbeddingClient.java`、`SiliconFlowEmbeddingClient.java`、`EmbeddingService.java`、`EmbeddingServiceImpl.java` | `AiEmbeddingProperties`(已存在)、`AiProviderProperties`(已存在)、okhttp、jackson、`syncHttpClient`(已存在) |
| **6.3b 配置 + 向量写入（4 新建 + 1 删除）** | `config/RagDefaultProperties.java`、`rag/core/vector/VectorStoreService.java`、`PgVectorStoreService.java`、`PgVectorStoreAdmin.java`；**删除** `rag/core/vector/LoggingVectorStoreAdmin.java` | `EmbeddedChunk`(6.2)、`JdbcTemplate`、`ObjectMapper` |
| **6.3c 摄取端口 + 向量落点（5）** | `core/ingest/VectorTarget.java`、`DocumentRef.java`、`core/ingest/sink/ChunkSink.java`、`ChunkIndexWriter.java`、`core/ingest/embed/ChunkEmbeddingService.java` | 6.3a + 6.3b |
| **6.3d 数据库表（1）** | `src/main/resources/db/t_knowledge_vector.sql` | pgvector 扩展 |

每批完成后执行一次编译：`.\mvnw.cmd -DskipTests compile`（PowerShell，在 `backend` 目录）。

> ⚠ **`LoggingVectorStoreAdmin` 必须删除**：`PgVectorStoreAdmin` 带 `@ConditionalOnProperty(rag.vector.type=pg)`，
> yml 已开启 pg，此时容器里会同时存在两个 `VectorStoreAdmin` bean；而
> `KnowledgeBaseServiceImpl` / `KnowledgeBaseCleanupConsumer` 已按接口单例注入，**不删占位实现会 `NoUniqueBeanDefinitionException` 直接启动失败**。

> 已存在、**不要重复创建、不要改动**：`rag/core/vector/VectorSpaceSpec.java`、`VectorSpaceId.java`、`VectorStoreAdmin.java`。

---

## 4. 完整源码（按批次复制；已删 License 头、已换包名与异常）

### 6.3a-1 `rag/infra/embedding/EmbeddingClient.java`

```java
package org.example.testrag.rag.infra.embedding;

import org.example.testrag.config.AiEmbeddingProperties;
import org.example.testrag.config.AiProviderProperties;

import java.util.List;

/**
 * 文本嵌入客户端接口
 * <p>
 * 一个提供方一个实现，按 {@link #provider()} 与 {@code ai.embedding.candidates[].provider} 对齐；
 * 候选（模型名 / 维度）与凭证（url / api-key / endpoint）由调用方解析后传入，客户端只管发请求
 */
public interface EmbeddingClient {

    /**
     * 提供商标识，须与 {@code ai.embedding.candidates[].provider} 一致，如 siliconflow
     */
    String provider();

    /**
     * 单文本向量化
     *
     * @param text      待向量化文本
     * @param candidate 嵌入模型候选（提供 model 真名与 dimension）
     * @param provider  提供方凭证（提供 url / api-key / endpoint）
     * @return 向量
     */
    List<Float> embed(String text, AiEmbeddingProperties.Candidate candidate, AiProviderProperties.Provider provider);

    /**
     * 批量向量化，结果与入参顺序严格一致
     */
    List<List<Float>> embedBatch(List<String> texts, AiEmbeddingProperties.Candidate candidate,
                                AiProviderProperties.Provider provider);
}
```

### 6.3a-2 `rag/infra/embedding/AbstractOpenAIStyleEmbeddingClient.java`

```java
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
```

### 6.3a-3 `rag/infra/embedding/SiliconFlowEmbeddingClient.java`

```java
package org.example.testrag.rag.infra.embedding;

import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * SiliconFlow 嵌入客户端：OpenAI 兼容 {@code /v1/embeddings}
 * <p>
 * 凭证复用 {@code ai.providers.siliconflow}；单次请求批量上限 32
 */
@Service
public class SiliconFlowEmbeddingClient extends AbstractOpenAIStyleEmbeddingClient {

    public SiliconFlowEmbeddingClient(@Qualifier("syncHttpClient") OkHttpClient httpClient,
                                      ObjectMapper objectMapper) {
        super(httpClient, objectMapper);
    }

    @Override
    public String provider() {
        return "siliconflow";
    }

    @Override
    protected int maxBatchSize() {
        return 32;
    }
}
```

### 6.3a-4 `rag/infra/embedding/EmbeddingService.java`

```java
package org.example.testrag.rag.infra.embedding;

import java.util.List;

/**
 * 向量化服务接口
 * <p>
 * 使用场景：
 * - 文档切片后向量化写入向量库（Indexing，本阶段主用途）
 * - 查询问题向量化用于检索（Retrieval，后续阶段）
 * <p>
 * 注意事项：
 * - 带 modelId 的重载为**强约束版本**：模型必须已在 {@code ai.embedding.candidates} 登记，否则抛错，不回落到默认模型
 * - 批量接口返回结果与输入 texts 顺序严格一致
 */
public interface EmbeddingService {

    /**
     * 默认模型单文本向量化
     */
    List<Float> embed(String text);

    /**
     * 指定模型单文本向量化（不降级）
     *
     * @param modelId {@code ai.embedding.candidates[].id}
     */
    List<Float> embed(String text, String modelId);

    /**
     * 默认模型批量向量化
     */
    List<List<Float>> embedBatch(List<String> texts);

    /**
     * 指定模型批量向量化（不降级）
     */
    List<List<Float>> embedBatch(List<String> texts, String modelId);

    /**
     * 默认模型维度；无候选时返回 0
     */
    default int dimension() {
        return 0;
    }
}
```

### 6.3a-5 `rag/infra/embedding/EmbeddingServiceImpl.java`

```java
package org.example.testrag.rag.infra.embedding;

import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.config.AiEmbeddingProperties;
import org.example.testrag.config.AiProviderProperties;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 向量化服务实现：modelId → 候选 → 提供方凭证 → 派发客户端
 * <p>
 * 等价于蓝本 {@code RoutingEmbeddingService} 的「解析 + 派发」内核，但**不引入** ragent 的档位/健康/故障转移骨架
 * （见 §2 D5）：testrag 当前仅单候选、无在线 chat 场景，故只保留强校验与顺序对齐语义
 */
@Slf4j
@Service
public class EmbeddingServiceImpl implements EmbeddingService {

    private final AiEmbeddingProperties embeddingProperties;
    private final AiProviderProperties providerProperties;
    private final Map<String, EmbeddingClient> clientsByProvider;

    public EmbeddingServiceImpl(AiEmbeddingProperties embeddingProperties,
                               AiProviderProperties providerProperties,
                               List<EmbeddingClient> clients) {
        this.embeddingProperties = embeddingProperties;
        this.providerProperties = providerProperties;
        this.clientsByProvider = clients.stream()
                .collect(Collectors.toMap(EmbeddingClient::provider, Function.identity()));
    }

    @Override
    public List<Float> embed(String text) {
        AiEmbeddingProperties.Candidate candidate = resolveDefaultCandidate();
        return resolveClient(candidate).embed(text, candidate, resolveProvider(candidate));
    }

    @Override
    public List<Float> embed(String text, String modelId) {
        AiEmbeddingProperties.Candidate candidate = resolveCandidate(modelId);
        return resolveClient(candidate).embed(text, candidate, resolveProvider(candidate));
    }

    @Override
    public List<List<Float>> embedBatch(List<String> texts) {
        AiEmbeddingProperties.Candidate candidate = resolveDefaultCandidate();
        return resolveClient(candidate).embedBatch(texts, candidate, resolveProvider(candidate));
    }

    @Override
    public List<List<Float>> embedBatch(List<String> texts, String modelId) {
        AiEmbeddingProperties.Candidate candidate = resolveCandidate(modelId);
        return resolveClient(candidate).embedBatch(texts, candidate, resolveProvider(candidate));
    }

    @Override
    public int dimension() {
        Integer dim = resolveDefaultCandidate().getDimension();
        return dim == null ? 0 : dim;
    }

    /**
     * 默认候选：优先 {@code ai.embedding.default-model}，未配置则取 priority 最小者
     */
    private AiEmbeddingProperties.Candidate resolveDefaultCandidate() {
        List<AiEmbeddingProperties.Candidate> candidates = requireCandidates();
        String defaultModel = embeddingProperties.getDefaultModel();
        if (StringUtils.hasText(defaultModel)) {
            return candidates.stream()
                    .filter(c -> defaultModel.equals(c.getId()))
                    .findFirst()
                    .orElseThrow(() -> new ServiceException("默认嵌入模型未在候选列表登记: " + defaultModel));
        }
        return candidates.stream()
                .min(Comparator.comparing(AiEmbeddingProperties.Candidate::getPriority,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .orElseThrow(() -> new ServiceException("嵌入模型候选列表为空"));
    }

    /**
     * 强约束解析：modelId 必填且必须已登记，禁止回落到默认模型
     */
    private AiEmbeddingProperties.Candidate resolveCandidate(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            throw new ServiceException("嵌入模型 ID 不能为空");
        }
        return requireCandidates().stream()
                .filter(c -> modelId.equals(c.getId()))
                .findFirst()
                .orElseThrow(() -> new ServiceException("嵌入模型不可用: " + modelId));
    }

    private List<AiEmbeddingProperties.Candidate> requireCandidates() {
        List<AiEmbeddingProperties.Candidate> candidates = embeddingProperties.getCandidates();
        if (candidates == null || candidates.isEmpty()) {
            throw new ServiceException("未配置任何嵌入模型（ai.embedding.candidates）");
        }
        return candidates;
    }

    private EmbeddingClient resolveClient(AiEmbeddingProperties.Candidate candidate) {
        EmbeddingClient client = clientsByProvider.get(candidate.getProvider());
        if (client == null) {
            throw new ServiceException("嵌入模型提供方无对应客户端: " + candidate.getProvider());
        }
        return client;
    }

    /**
     * 提供方凭证解析：当前仅接入 siliconflow，按提供方 id 取 {@code ai.providers.*} 凭证
     */
    private AiProviderProperties.Provider resolveProvider(AiEmbeddingProperties.Candidate candidate) {
        String providerId = candidate.getProvider();
        if (!StringUtils.hasText(providerId)) {
            throw new ServiceException("嵌入模型未配置提供方: " + candidate.getId());
        }
        AiProviderProperties.Provider provider = providerProperties.getSiliconflow();
        if (provider == null) {
            throw new ServiceException("嵌入模型提供方凭证缺失: " + providerId
                    + "（ai.providers." + providerId + "）");
        }
        return provider;
    }
}
```

---

### 6.3b-1 `config/RagDefaultProperties.java`

```java
package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * RAG 系统默认配置（application.yml 中 rag.default 段）
 * <p>
 * 维度是**部署级硬约束**：既决定 pgvector 建表列宽，也由 {@code VectorTarget} 携带做写入前维度校验，
 * 两处必须一致（当前均为 1536）
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "rag.default")
public class RagDefaultProperties {

    /**
     * 默认向量集合名称（共享表模型下仅作缺省逻辑名）
     */
    private String collectionName;

    /**
     * 向量维度，须与 embedding 模型输出维度一致
     */
    private Integer dimension;

    /**
     * 向量相似度度量类型，如 COSINE
     */
    private String metricType;
}
```

### 6.3b-2 `rag/core/vector/VectorStoreService.java`

```java
package org.example.testrag.rag.core.vector;

import org.example.testrag.core.chunk.model.EmbeddedChunk;

import java.util.List;

/**
 * 向量存储服务接口
 */
public interface VectorStoreService {

    /**
     * 批量建立文档的向量索引
     *
     * @param collectionName 向量空间名称（知识库 collectionName）
     * @param docId          文档唯一标识
     * @param chunks         文档切片列表，须包含已计算好的 embedding
     */
    void indexDocumentChunks(String collectionName, String docId, List<EmbeddedChunk> chunks);

    /**
     * 更新单个 chunk 的向量索引
     *
     * @param collectionName 向量空间名称（知识库 collectionName）
     * @param docId          文档唯一标识
     * @param chunk          待更新的文档切片，须包含最新的 embedding
     */
    void updateChunk(String collectionName, String docId, EmbeddedChunk chunk);

    /**
     * 删除文档的所有向量索引
     *
     * @param collectionName 向量空间名称（知识库 collectionName）
     * @param docId          文档唯一标识
     */
    void deleteDocumentVectors(String collectionName, String docId);

    /**
     * 删除指定的单个 chunk 向量索引
     *
     * @param collectionName 向量空间名称（知识库 collectionName）
     * @param chunkId        chunk 的唯一标识
     */
    void deleteChunkById(String collectionName, String chunkId);

    /**
     * 批量删除指定 chunk 的向量索引
     *
     * @param collectionName 向量空间名称（知识库 collectionName）
     * @param chunkIds       chunk 唯一标识列表
     */
    void deleteChunksByIds(String collectionName, List<String> chunkIds);
}
```

### 6.3b-3 `rag/core/vector/PgVectorStoreService.java`

```java
package org.example.testrag.rag.core.vector;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "rag.vector.type", havingValue = "pg")
public class PgVectorStoreService implements VectorStoreService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public void indexDocumentChunks(String collectionName, String docId, List<EmbeddedChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return;
        }

        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        jdbcTemplate.batchUpdate(
                "INSERT INTO t_knowledge_vector (id, collection_name, content, metadata, embedding) VALUES (?, ?, ?, ?::jsonb, ?::vector)",
                chunks, chunks.size(), (ps, chunk) -> {
                    ps.setString(1, chunk.chunkId());
                    ps.setString(2, collectionName);
                    ps.setString(3, chunk.content());
                    ps.setString(4, buildMetadataJson(docId, chunk));
                    ps.setString(5, toVectorLiteral(chunk.embedding()));
                });

        log.info("批量写入向量到 PostgreSQL，collectionName={}, docId={}, count={}", collectionName, docId, chunks.size());
    }

    @Override
    public void deleteDocumentVectors(String collectionName, String docId) {
        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        int deleted = jdbcTemplate.update(
                "DELETE FROM t_knowledge_vector WHERE collection_name = ? AND metadata->>'doc_id' = ?",
                collectionName, docId);
        log.info("删除文档向量，collectionName={}, docId={}, deleted={}", collectionName, docId, deleted);
    }

    @Override
    public void deleteChunkById(String collectionName, String chunkId) {
        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        jdbcTemplate.update("DELETE FROM t_knowledge_vector WHERE id = ?", chunkId);
    }

    @Override
    public void deleteChunksByIds(String collectionName, List<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        String placeholders = chunkIds.stream().map(id -> "?").collect(java.util.stream.Collectors.joining(", "));
        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        int deleted = jdbcTemplate.update("DELETE FROM t_knowledge_vector WHERE id IN (" + placeholders + ")", chunkIds.toArray());
        log.info("批量删除 chunk 向量，collectionName={}, count={}, deleted={}", collectionName, chunkIds.size(), deleted);
    }

    @Override
    public void updateChunk(String collectionName, String docId, EmbeddedChunk chunk) {
        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        jdbcTemplate.update(
                "INSERT INTO t_knowledge_vector (id, collection_name, content, metadata, embedding) VALUES (?, ?, ?, ?::jsonb, ?::vector) " +
                        "ON CONFLICT (id) DO UPDATE SET collection_name = EXCLUDED.collection_name, content = EXCLUDED.content, metadata = EXCLUDED.metadata, embedding = EXCLUDED.embedding",
                chunk.chunkId(),
                collectionName,
                chunk.content(),
                buildMetadataJson(docId, chunk),
                toVectorLiteral(chunk.embedding())
        );
    }

    private String buildMetadataJson(String docId, EmbeddedChunk chunk) {
        // 结构化元数据统一走唯一序列化点：新增字段自动出现在所有索引后端，不必逐个后端补写
        Map<String, Object> meta = new LinkedHashMap<>(chunk.metadata().toMap());
        meta.put("doc_id", docId);
        meta.put("chunk_index", chunk.index());
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception e) {
            throw new RuntimeException("元数据序列化失败", e);
        }
    }

    private String toVectorLiteral(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(embedding[i]);
        }
        return sb.append("]").toString();
    }
}
```

### 6.3b-4 `rag/core/vector/PgVectorStoreAdmin.java`

```java
package org.example.testrag.rag.core.vector;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.config.RagDefaultProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "rag.vector.type", havingValue = "pg")
public class PgVectorStoreAdmin implements VectorStoreAdmin {

    private final JdbcTemplate jdbcTemplate;
    private final RagDefaultProperties ragDefaultProperties;

    @Override
    public void ensureVectorSpace(VectorSpaceSpec spec) {
        String indexName = "idx_kv_embedding_hnsw";

        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM pg_indexes WHERE indexname = ?", Integer.class, indexName);

        if (count != null && count > 0) {
            log.debug("HNSW索引已存在: {}", indexName);
            return;
        }

        int dimension = ragDefaultProperties.getDimension();
        log.info("创建pgvector HNSW索引，维度: {}", dimension);
        jdbcTemplate.execute(String.format("CREATE INDEX IF NOT EXISTS %s ON t_knowledge_vector USING hnsw (embedding vector_cosine_ops)", indexName));
    }

    @Override
    public boolean vectorSpaceExists(VectorSpaceId spaceId) {
        try {
            // noinspection SqlDialectInspection,SqlNoDataSourceInspection
            jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_knowledge_vector LIMIT 1", Integer.class);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void dropVectorSpace(String collectionName) {
        // PG 为共享表：仅删除该 collection 的残留向量行，不动共享 HNSW 索引
        // 常规情况下文档删除已逐一清理，此处多为 0 行的兜底
        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        int deleted = jdbcTemplate.update("DELETE FROM t_knowledge_vector WHERE collection_name = ?", collectionName);
        log.info("已删除 collection={} 的残留向量行，count={}", collectionName, deleted);
    }
}
```

> **删除** `rag/core/vector/LoggingVectorStoreAdmin.java`（占位实现，被上面的真实实现取代）。

---

### 6.3c-1 `core/ingest/VectorTarget.java`

```java
package org.example.testrag.core.ingest;

/**
 * 向量落点身份：块写到哪个逻辑分区、用哪个模型、必须是多少维，由知识库配置（L2）与部署配置（L1）合成
 * <p>
 * {@link #partition} 是逻辑分区键，与 {@code rag.core.vector.VectorSpaceId} 表示的物理空间（PG 下是共享表与共享索引，
 * Milvus 下是 collection）不是一回事，两者都别叫 collectionName；模型与维度随身携带，缺一个都不允许落到系统默认值
 *
 * @param partition      逻辑分区键，取自知识库的 collection_name
 * @param embeddingModel 嵌入模型 ID，取自知识库配置
 * @param dimension      向量维度，取自部署级配置，全局硬约束
 */
public record VectorTarget(String partition, String embeddingModel, int dimension) {

    public VectorTarget {
        if (partition == null || partition.isBlank()) {
            throw new IllegalArgumentException("partition 不能为空");
        }
        if (embeddingModel == null || embeddingModel.isBlank()) {
            throw new IllegalArgumentException("embeddingModel 不能为空，partition=" + partition
                    + "——嵌入模型是知识库级约束性配置，不允许回落到系统默认");
        }
        if (dimension <= 0) {
            throw new IllegalArgumentException("dimension 必须 > 0，实际 " + dimension);
        }
    }
}
```

### 6.3c-2 `core/ingest/DocumentRef.java`

```java
package org.example.testrag.core.ingest;

/**
 * 文档身份：纯数据，字节从上传、URL 还是飞书来是内核之前的事，内核不认识取数方式
 * <p>
 * docId 还会传给解析器给图片资产命名 {@code assets/{docId}/...}，漏传则资产落进随机目录、与文档失联
 *
 * @param docId    文档 ID，决定资产归属与落库归属
 * @param kbId     所属知识库 ID，决定关系库归属
 * @param filename 原始文件名，供类型识别与溯源，可为空（删除路径不需要）
 */
public record DocumentRef(String docId, String kbId, String filename) {

    public DocumentRef {
        if (docId == null || docId.isBlank()) {
            throw new IllegalArgumentException("docId 不能为空");
        }
        if (kbId == null || kbId.isBlank()) {
            throw new IllegalArgumentException("kbId 不能为空，docId=" + docId);
        }
    }

    /**
     * 删除路径用：不需要文件名
     */
    public static DocumentRef of(String docId, String kbId) {
        return new DocumentRef(docId, kbId, null);
    }
}
```

### 6.3c-3 `core/ingest/sink/ChunkSink.java`

```java
package org.example.testrag.core.ingest.sink;

import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.DocumentRef;
import org.example.testrag.core.ingest.VectorTarget;

import java.util.List;

/**
 * 索引落点端口：内核只认这个接口，实现住在各自模块里
 * <p>
 * 内核注入 {@code List<ChunkSink>} 扇出，实现间先后由 Spring 的 {@code @Order} 决定，全部包在内核落库步骤的同一个事务里；
 * 只暴露"整体替换"而非删 + 写两个方法，先删后建的顺序由实现自己保证（向量装饰器链靠它构成 upsert 语义）
 */
public interface ChunkSink {

    /**
     * 用给定的块整体替换该文档已有的块，空列表表示该文档不产生任何块
     */
    void replaceDocument(VectorTarget target, DocumentRef doc, List<EmbeddedChunk> chunks);

    /**
     * 清除该文档的全部块
     */
    void deleteDocument(VectorTarget target, DocumentRef doc);
}
```

### 6.3c-4 `core/ingest/sink/ChunkIndexWriter.java`

```java
package org.example.testrag.core.ingest.sink;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.DocumentRef;
import org.example.testrag.core.ingest.VectorTarget;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

/**
 * 索引扇出：把块整体写进全部落点，事务边界在此
 * <p>
 * 加一个索引后端 = 加一个 {@link ChunkSink} bean，本类与内核都一行不改
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChunkIndexWriter {

    private final List<ChunkSink> sinks;
    private final TransactionOperations transactionOperations;

    /**
     * 整体替换该文档的块：全部落点在同一个事务里
     */
    public void replaceDocument(VectorTarget target, DocumentRef doc, List<EmbeddedChunk> chunks) {
        transactionOperations.executeWithoutResult(status ->
                sinks.forEach(sink -> sink.replaceDocument(target, doc, chunks)));
        log.info("块索引写入完成 docId={} 分区={} 块数={} 落点数={}",
                doc.docId(), target.partition(), chunks.size(), sinks.size());
    }

    public void deleteDocument(VectorTarget target, DocumentRef doc) {
        transactionOperations.executeWithoutResult(status ->
                sinks.forEach(sink -> sink.deleteDocument(target, doc)));
    }
}
```

### 6.3c-5 `core/ingest/embed/ChunkEmbeddingService.java`

```java
package org.example.testrag.core.ingest.embed;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.chunk.model.Chunk;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.rag.infra.embedding.EmbeddingService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 向量化：模型与维度都取自 {@link VectorTarget}，没有可空入参可以回落到系统默认模型
 * <p>
 * 住在编排层而不是分块层：落点是编排层的概念，放在分块层会形成模态层反向依赖编排层的回边
 */
@Service
@RequiredArgsConstructor
public class ChunkEmbeddingService {

    private final EmbeddingService embeddingService;

    /**
     * 为块列表计算向量，逐条校验维度：物理空间的列宽写死在建表语句里，不校验则错误漂到向量库类型转换才暴露
     *
     * @param chunks 待向量化的块，向量文本已由装配阶段保证非空
     * @param target 向量落点：提供模型与必须匹配的维度
     * @return 已向量化的块，与入参一一对应且顺序一致
     */
    public List<EmbeddedChunk> embed(List<Chunk> chunks, VectorTarget target) {
        if (chunks == null || chunks.isEmpty()) {
            return List.of();
        }
        List<String> texts = chunks.stream().map(Chunk::embeddingText).toList();
        List<List<Float>> vectors = embeddingService.embedBatch(texts, target.embeddingModel());
        if (vectors == null || vectors.size() != chunks.size()) {
            throw new ServiceException(String.format("向量结果条数与分块不符：期望 %d，实际 %s",
                    chunks.size(), vectors == null ? "null" : String.valueOf(vectors.size())));
        }

        List<EmbeddedChunk> result = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            List<Float> row = vectors.get(i);
            if (row == null || row.isEmpty()) {
                throw new ServiceException("向量结果缺失，序号：" + i);
            }
            if (row.size() != target.dimension()) {
                throw new ServiceException(String.format(
                        "嵌入维度与部署级向量空间不符：模型 %s 输出 %d 维，物理空间要求 %d 维（分区 %s）"
                                + "——请改用同维度的嵌入模型，或调整部署级维度并重建向量空间",
                        target.embeddingModel(), row.size(), target.dimension(), target.partition()));
            }
            float[] vector = new float[row.size()];
            for (int j = 0; j < row.size(); j++) {
                vector[j] = row.get(j);
            }
            result.add(new EmbeddedChunk(chunks.get(i), vector));
        }
        return result;
    }
}
```

### 6.3c-6 `rag/core/vector/sink/VectorChunkSink.java`

```java
package org.example.testrag.rag.core.vector.sink;

import lombok.RequiredArgsConstructor;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.DocumentRef;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.core.ingest.sink.ChunkSink;
import org.example.testrag.rag.core.vector.VectorStoreService;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 向量落点：委托既有的向量写入服务
 * <p>
 * 注入的 {@link VectorStoreService} 是一条装饰器链（图谱同步 → 关键词同步 → PG / Milvus），未启用的
 * 后端不注册装饰器；要把关键词或图谱从向量写入的副作用提升为一等落点，各加一个 {@link ChunkSink}
 * bean、删掉对应装饰器即可，内核与写入器都不用改
 */
@Component
@RequiredArgsConstructor
@Order(Ordered.LOWEST_PRECEDENCE)
public class VectorChunkSink implements ChunkSink {

    private final VectorStoreService vectorStoreService;

    @Override
    public void replaceDocument(VectorTarget target, DocumentRef doc, List<EmbeddedChunk> chunks) {
        // 先删后建：装饰器链的图谱同步正是依赖这个顺序构成 upsert 语义，
        // 顺序留在实现内部，不暴露给调用方
        vectorStoreService.deleteDocumentVectors(target.partition(), doc.docId());
        if (!chunks.isEmpty()) {
            vectorStoreService.indexDocumentChunks(target.partition(), doc.docId(), chunks);
        }
    }

    @Override
    public void deleteDocument(VectorTarget target, DocumentRef doc) {
        vectorStoreService.deleteDocumentVectors(target.partition(), doc.docId());
    }
}
```

> 注意：testrag 当前**没有**图谱/关键词装饰器，`VectorStoreService` 直接就是 `PgVectorStoreService`，
> 注释里的「装饰器链」是蓝本原样保留的设计说明（新增装饰器时按此顺序叠加即可），不要为它现在只挂一个实现而改写注释。

---

### 6.3d-1 `src/main/resources/db/t_knowledge_vector.sql`

```sql
-- ============================================
-- 向量存储表（阶段 6.3：pgvector）
-- 需先安装 pgvector 扩展；维度 1536 与 rag.default.dimension 及嵌入模型输出一致
-- HNSW 索引名 idx_kv_embedding_hnsw 与 PgVectorStoreAdmin.ensureVectorSpace 的检查名一致，
-- 故手动建表后应用启动/建库时 ensureVectorSpace 会幂等跳过，不会重复建索引
-- ============================================
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS t_knowledge_vector (
    id              VARCHAR(20) PRIMARY KEY,
    collection_name VARCHAR(64) NOT NULL,
    content         TEXT,
    metadata        JSONB,
    embedding       vector(1536)
);

CREATE INDEX IF NOT EXISTS idx_kv_collection_name ON t_knowledge_vector (collection_name);
CREATE INDEX IF NOT EXISTS idx_kv_metadata ON t_knowledge_vector USING gin(metadata);
CREATE INDEX IF NOT EXISTS idx_kv_embedding_hnsw ON t_knowledge_vector USING hnsw (embedding vector_cosine_ops);

COMMENT ON TABLE  t_knowledge_vector                 IS '知识库向量存储表';
COMMENT ON COLUMN t_knowledge_vector.id              IS '分块ID';
COMMENT ON COLUMN t_knowledge_vector.collection_name IS '知识库Collection';
COMMENT ON COLUMN t_knowledge_vector.content         IS '分块文本内容';
COMMENT ON COLUMN t_knowledge_vector.metadata        IS '元数据';
COMMENT ON COLUMN t_knowledge_vector.embedding       IS '向量';
```

---

## 5. 配置与依赖：本阶段 pom / yml 均无变更

- **pom.xml 不动**：Jackson（`spring-boot-starter-web`）、okhttp 4.12.0、`JdbcTemplate`（mybatis-plus 传递引入的 jdbc starter）、
  postgresql 驱动、lombok 全部已具备。
- **application.yml 不动**：`rag.vector.type=pg`、`rag.default.collection-name/dimension/metric-type`、
  `ai.embedding.default-model/candidates`、`ai.providers.siliconflow.url/api-key/endpoints.embedding` **均已存在**。
- **不新增 @Configuration**：`PgVectorStoreService` / `PgVectorStoreAdmin` / `VectorChunkSink` / `ChunkIndexWriter` /
  `ChunkEmbeddingService` / `EmbeddingServiceImpl` / `SiliconFlowEmbeddingClient` 全部靠组件扫描装配；
  `List<EmbeddingClient>`、`List<ChunkSink>` 构造器注入自动收齐；
  `TransactionOperations`（Spring Boot 的 `TransactionTemplate`）由 `TransactionAutoConfiguration` 在存在
  `PlatformTransactionManager` 时自动装配（mybatis-plus 已提供）。
- **唯一需要人工执行的部署动作**：在 testrag 库执行 `db/t_knowledge_vector.sql`（建扩展 + 表 + 索引），见 §6.2。

---

## 6. 验收（四批源码落地后执行）

### 6.1 编译门（必过）

```powershell
.\mvnw.cmd -DskipTests compile
```

### 6.2 数据库准备（必做）

用 psql 或你惯用的客户端，对 testrag 库执行 `src/main/resources/db/t_knowledge_vector.sql`
（连接信息见 yml：`127.0.0.1:5433/testrag`，账号 `postgres`）。
前置：该 PG 实例已安装 **pgvector 扩展**（`CREATE EXTENSION IF NOT EXISTS vector` 需要相应权限）。

核对：
```sql
SELECT extname FROM pg_extension WHERE extname = 'vector';
\d t_knowledge_vector
```

### 6.3 启动 + 幂等核对（必做，无需真实模型调用）

1. 启动应用。
2. 调知识库创建接口新建一个知识库 → 观察日志出现 `PgVectorStoreAdmin` 相关输出；
   再查 `pg_indexes`：
   ```sql
   SELECT indexname FROM pg_indexes WHERE tablename = 't_knowledge_vector';
   ```
   应含 `idx_kv_embedding_hnsw`（若 SQL 已建，则应出现 `HNSW索引已存在` 的 debug 日志，不重复创建）。
3. 再新建另一个知识库，确认 `ensureVectorSpace` 幂等、无报错。
4. 删除该知识库（走事务消息清理）→ 确认 `KnowledgeBaseCleanupConsumer` 调 `dropVectorSpace` 时
   日志出现「已删除 collection=... 的残留向量行，count=0」。

### 6.4 行为核对（建议用一个临时 JUnit 5 测试；核对完成后可删除）

在 `src/test/java/org/example/testrag/core/ingest/EmbeddingVectorBehaviorTest.java` 新建**临时**核对测试。
需要真实 `SILICONFLOW_API_KEY` 的部分可先跑「不联网」分支，联网分支按需开启：

- **维度守卫（不需联网）**：构造一个 `VectorTarget("kb_demo", "qwen-emb-8b", 1536)` 与一个假 `EmbeddingService`
  （返回 8 维向量的匿名实现），断言 `ChunkEmbeddingService.embed(...)` 抛 `ServiceException` 且消息含「嵌入维度与部署级向量空间不符」。
- **模型 ID 强校验（不需联网）**：`new EmbeddingServiceImpl(props 空候选, providers, List.of())`，
  断言 `embedBatch(texts, "qwen-emb-8b")` 抛 `ServiceException`（模型不可用）。
- **顺序 + 落库（需真实 key + PG）**：
  1. 用 Spring 上下文取 `EmbeddingService`，`embedBatch(List.of("你好","世界"), "qwen-emb-8b")` → 2 条、每条 1536 维。
  2. 组 2 个 `Chunk`（`new Chunk(id, 0/1, content, embeddingText, ChunkMetadata.empty())`）→
     `ChunkEmbeddingService.embed(chunks, target)` → `EmbeddedChunk` 数与顺序一致、`dimension()` 均为 1536。
  3. `ChunkIndexWriter.replaceDocument(target, DocumentRef.of("doc_demo","kb_demo"), embedded)` →
     查 `SELECT count(*) FROM t_knowledge_vector WHERE collection_name='kb_demo'` 应=2。
  4. 调 `deleteDocumentVectors("kb_demo","doc_demo")` → 再查应为 0（脏数据用 `dropVectorSpace('kb_demo')` 兜底）。

### 6.5 完成边界（本阶段做到哪、不做什么）

- **做到**：6.3a~6.3d 共 15 个新文件、删除 `LoggingVectorStoreAdmin`、编译通过、应用可正常启动、
  KB 创建/删除对向量库产生真实副作用、`EmbeddedChunk` 到 pgvector 的写入链路可手工跑通。
- **不做**：不建 `t_knowledge_document_chunk` 关系表 / DO / Mapper 与 `RelationalChunkSink`（6.4）；
  不实现 `DefaultIngestionKernel` / `IngestionSpec` / `IngestionOutcome` / `ChunkerNode` 编排（6.4）；
  不做向量**检索**（`VectorRetrieverService` / `PgVectorRetrieverService` 属后续检索阶段）；
  不搬 ragent 的 `infra.model` 路由器（D5=A）；不接页面 3 的 Chunk 管理接口（页面 3 单独做）。
- 下一阶段（按既定顺序 A）：**页面 3 Chunk 管理（功能 18–23）**；之后 **6.4 摄取内核**（identity→parse→chunk→embed→index 五步编排，
  含功能 13「开始分块」），届时 `ChunkEmbeddingService` / `ChunkIndexWriter` / `VectorChunkSink` 迎来真实调用方。

