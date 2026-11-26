# 阶段 7.1 向量检索读侧（Vector Retriever）执行提示词

> 复刻蓝本：`E:\IdeaProjects\ragent`（包根 `com.nageoffer.ai.ragent`，多 module）
> 目标工程：`E:\IdeaProjects\testrag\backend`（单 module，包根 `org.example.testrag`）
> 本文件自包含：所有源码已内联，无需再查阅蓝本或其它参考文件。
> 编译：`cd E:\IdeaProjects\testrag\backend; .\mvnw.cmd -DskipTests compile`
>
> 本阶段开启 **RAG 问答消费链路（阶段 7）** 的第一块地基：**向量检索读侧**。
> 阶段 6 已完成「写」（文档 → 解析 → 分块 → 嵌入 → 写入 `t_knowledge_vector`），但 testrag 的 `VectorStoreService` 只有 `index/update/delete`，**没有任何相似度查询能力**。问答无从检索。本阶段补齐对称的「读」侧。

---

## §0 硬约束与复刻约定（逐条遵守）

1. **删 License 头**：每个文件直接以 `package` 开头。
2. **包名替换**：`com.nageoffer.ai.ragent.*` → `org.example.testrag.*`。
3. **永久忽略审计**：`@LogRecord`、`bizChangeLogContext`、`audit` 包一律不引入。
4. **不简化**排序规则、归一化、跨库过滤等细节，保留蓝本注释里的设计理由。
5. **不要新增无关代码**；本阶段是纯地基，**不新增 Controller / Service 编排 / HTTP 端点**（读侧的调用方是后续 7.x 的检索通道，当前无调用方属正常）。

### 关键差异（testrag 与蓝本不同，必须按 testrag 现状写）

| 项 | 蓝本 ragent | testrag 现状（本阶段按此写） |
|---|---|---|
| 通用模型包 | `framework.convention.RetrievedChunk / RetrievedChunkKey` | 放到 **`common.convention`** 包（与 testrag 现有 `common.convention.exception/result` 同级） |
| 检索请求模型 | `rag.core.retrieval.RetrieveRequest` | testrag **无 `rag.core.retrieval` 包**，本阶段新建 `org.example.testrag.rag.core.retrieval.RetrieveRequest` |
| Embedding 接口 | `infra.embedding.EmbeddingService#embed(String) → List<Float>` | 在 **`org.example.testrag.rag.infra.embedding.EmbeddingService`**，签名一致（`List<Float> embed(String)`），直接注入 |
| 向量后端开关 | `@ConditionalOnProperty(name="rag.vector.type", havingValue="pg")` | testrag `PgVectorStoreService` 已用此注解且工程可启动 → 配置已存在，直接沿用同名注解 |
| 向量表 | `t_knowledge_vector(id, collection_name, content, metadata jsonb, embedding vector)` | testrag 写侧同表同列（已核对 `PgVectorStoreService` 的 INSERT/DELETE），检索 SQL 直接复用 |
| `JdbcTemplate` | Spring 自动装配 | testrag 写侧已注入，直接复用 |

---

## §1 本阶段目标与层职责

交付与写侧对称的**读侧原子能力**，5 个新文件：

1. `RetrievedChunk`：检索命中结果通用模型（id / text / score / collectionName / docId / chunkIndex / docName）+ 唯一排序规则 `BY_SCORE_DESC`。
2. `RetrievedChunkKey`：命中块去重键（优先 id，缺失时对 text 取 SHA-256），供后续 RRF 融合 / 去重用。
3. `RetrieveRequest`：检索请求（query / topK / 单 collection / 多 collection / metadataFilters），含 `getEffectiveCollectionNames()` 归一逻辑。
4. `VectorRetrieverService`：向量检索读侧接口（`retrieve` / `retrieveByVector` / `embedAndNormalize` / `supportsGlobalRetrieval`）。
5. `PgVectorRetrieverService`：基于 pgvector 的实现，单库/多库共用一条带 `collection_name IN (...)` 的 SQL，余弦距离 `<=>` 排序，查询前设置 HNSW 召回参数。

**职责边界**：
- 本阶段只负责「给定向量/问题 + collection 集合 + topK → 返回按余弦倒序的命中块（仅 id/text/collectionName/score 有值）」。
- **docId / chunkIndex / docName 不在本阶段填充**——蓝本里它们由后续的 `MetadataEnrichmentPostProcessor` 从 `metadata`/关系库富化，属 7.x 通道后处理阶段。
- 不做意图作用域、RRF 融合、重排、关键词（ES）、图谱、联网检索——全部后续阶段。

---

## §2 现状盘点（已核对，直接复用）

- 向量写侧：`org.example.testrag.rag.core.vector.PgVectorStoreService`（`@ConditionalOnProperty rag.vector.type=pg`，注入 `JdbcTemplate`），表 `t_knowledge_vector`。
- 嵌入服务：`org.example.testrag.rag.infra.embedding.EmbeddingService#embed(String)` 返回 `List<Float>`（默认模型 Qwen3-Embedding-8B，dim=1536）。
- 通用约定：`common.convention` 下已有 `exception`、`result` 子包；本阶段在其下新增两个顶层模型类。
- 依赖：hutool-all（`DigestUtil`）、Spring JDBC（`JdbcTemplate`）、Lombok 均已具备；**无需新增 Maven 依赖、无需新增配置、无需建表**。

### 决策点（已定，按此执行）

- **D1** 读侧与写侧一样用 `@ConditionalOnProperty(name="rag.vector.type", havingValue="pg")` 守护，保持后端可插拔（Milvus 等后续再接）。
- **D2** 查询向量在 Java 侧做 **L2 归一化**（与蓝本一致），配合余弦距离算子 `<=>`；写侧写入的向量是否归一不影响读侧正确性，读侧自行归一保证口径统一。
- **D3** 多 collection 用**单条 SQL 的 `IN` + 总 topK**（PG 支持跨库过滤，`supportsGlobalRetrieval()=true`），不做逐库 fan-out（那是不支持全局过滤的后端的兜底，后续通道层才会用到）。
- **D4** 向量用**字符串字面量** `?::vector` 拼接（与写侧 `toVectorLiteral` 完全同款），不用 PG 驱动的扩展类型，避免驱动适配问题。
- **D5** 检索前执行 `SET hnsw.ef_search=200` 与 `SET hnsw.iterative_scan=relaxed_order` 提升过滤召回（pgvector ≥ 0.8），原样保留。
- **D6** 本阶段不暴露 HTTP 端点；验收以「编译通过 + 应用启动 bean 装配成功 + 对已写入向量手工检索验证」为准。

---

## §3 文件清单与执行批次

| 批次 | 文件 | 动作 |
|---|---|---|
| **A** | `common/convention/RetrievedChunk.java` | 新建（§4.1） |
| A | `common/convention/RetrievedChunkKey.java` | 新建（§4.2） |
| A | `rag/core/retrieval/RetrieveRequest.java` | 新建（§4.3，新包） |
| A | `rag/core/vector/VectorRetrieverService.java` | 新建（§4.4） |
| A | `rag/core/vector/PgVectorRetrieverService.java` | 新建（§4.5） |
| **B** | `.\mvnw.cmd -DskipTests compile` | 编译（§4.6）+ 启动装配核对（§5） |

---

## §4 完整源码

### 4.1 `common/convention/RetrievedChunk.java`（新建）

路径：`src/main/java/org/example/testrag/common/convention/RetrievedChunk.java`

```java
package org.example.testrag.common.convention;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Comparator;

/**
 * RAG 检索命中结果
 * <p>
 * 表示一次向量检索或相关性搜索命中的单条记录
 * 包含原始文档片段主键以及相关性得分
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class RetrievedChunk {

    /**
     * 相关性降序：缺分与非有限值沉底
     * 各取数与通道出口共用的唯一排序规则，下游截断与 RRF 均以该名次为基准。
     * 合法分数（余弦 / BM25 / 倒数名次）均为有限值；NaN 与 ±Infinity 只能来自上游缺陷，
     * 且 Float.compare 会把 NaN 当最大值，不归一就让毒值抢占最高名次
     */
    public static final Comparator<RetrievedChunk> BY_SCORE_DESC = (a, b) -> Float.compare(sortScore(b), sortScore(a));

    private static float sortScore(RetrievedChunk chunk) {
        Float score = chunk.getScore();
        return score == null || !Float.isFinite(score) ? Float.NEGATIVE_INFINITY : score;
    }

    /**
     * 命中记录的唯一标识（向量库主键 / chunk id）
     */
    private String id;

    /**
     * 命中的文本内容（被切分后的文档片段）
     */
    private String text;

    /**
     * 命中得分，数值越大相关性越高
     */
    private Float score;

    /**
     * 所属知识库 collection
     * 检索时由各后端从存储侧字段填充，用于按库推导意图归属；无库来源（如联网检索）为 null
     */
    private String collectionName;

    /**
     * 所属文档 ID
     * 检索后由元数据富化补齐，未富化时为 null
     */
    private String docId;

    /**
     * 分块在所属文档中的序号，从 0 开始
     * 检索后由元数据富化补齐，未富化时为 null
     */
    private Integer chunkIndex;

    /**
     * 所属文档名称，组装上下文时作为文档标题的内部锚点
     * 检索后由元数据富化补齐，未富化时为 null
     */
    private String docName;
}
```

### 4.2 `common/convention/RetrievedChunkKey.java`（新建）

路径：`src/main/java/org/example/testrag/common/convention/RetrievedChunkKey.java`

```java
package org.example.testrag.common.convention;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;

/**
 * 检索命中块的去重 / 归属键
 */
public final class RetrievedChunkKey {

    private RetrievedChunkKey() {
    }

    /**
     * 优先用 chunk id；id 缺失时退化为对 text 取 SHA-256，保证无库来源（联网检索等）也能稳定去重
     */
    public static String of(RetrievedChunk chunk) {
        return StrUtil.isNotBlank(chunk.getId())
                ? chunk.getId()
                : DigestUtil.sha256Hex(chunk.getText() == null ? "" : chunk.getText());
    }
}
```

### 4.3 `rag/core/retrieval/RetrieveRequest.java`（新建，新包）

路径：`src/main/java/org/example/testrag/rag/core/retrieval/RetrieveRequest.java`

```java
package org.example.testrag.rag.core.retrieval;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 向量检索请求参数：
 * - 支持基础 query + topK
 * - 支持指定单个 collectionName
 * - 支持多个逻辑 collection（一次检索跨库过滤，topK 为整个范围的总预算）
 * - 支持简单的 metadata 等值过滤（扩展项）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RetrieveRequest {

    /**
     * 用户自然语言问题 / 查询语句
     */
    private String query;

    /**
     * 返回 TopK，默认 5
     */
    @Builder.Default
    private int topK = 5;

    /**
     * 目标向量集合名称：为空走默认集合，非空按指定集合检索
     */
    private String collectionName;

    /**
     * 目标逻辑 Collection 列表
     * 多个值表示在同一次检索中按这些 Collection 过滤，topK 是整个过滤范围的总预算
     */
    private List<String> collectionNames;

    /**
     * 元数据等值过滤条件（扩展项）：key 为 metadata 字段名，value 为匹配值（AND 连接）
     */
    private Map<String, Object> metadataFilters;

    /**
     * 多 Collection 参数优先，旧的单 Collection 参数兼容已有调用方；去重、去空白、保序
     */
    public List<String> getEffectiveCollectionNames() {
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        if (collectionNames != null) {
            collectionNames.stream()
                    .filter(java.util.Objects::nonNull)
                    .map(String::trim)
                    .filter(value -> !value.isEmpty())
                    .forEach(normalized::add);
        }
        if (normalized.isEmpty() && collectionName != null && !collectionName.isBlank()) {
            normalized.add(collectionName.trim());
        }
        return List.copyOf(normalized);
    }
}
```

### 4.4 `rag/core/vector/VectorRetrieverService.java`（新建）

路径：`src/main/java/org/example/testrag/rag/core/vector/VectorRetrieverService.java`

```java
package org.example.testrag.rag.core.vector;

import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.rag.core.retrieval.RetrieveRequest;

import java.util.List;

/**
 * 向量检索服务接口（读侧）
 * <p>
 * 封装对向量库（pgvector / Milvus / ES KNN 等）的相似度查询能力，
 * 从向量库中查找与用户问题最相关的若干 Chunk，是 RAG Retrieval 阶段的读侧核心。
 * <p>
 * 工作流程：Query embedding → 相似度搜索 → 返回按相关性倒序的 {@link RetrievedChunk}。
 * 与写侧 {@link VectorStoreService} 读写分离，便于各自演进与后端替换。
 */
public interface VectorRetrieverService {

    /**
     * 根据自然语言 Query 检索（便捷重载）
     *
     * @param query 用户自然语言问题
     * @param topK  返回命中数量
     * @return 按相似度倒序的命中块列表
     */
    default List<RetrievedChunk> retrieve(String query, int topK) {
        RetrieveRequest req = RetrieveRequest.builder()
                .query(query)
                .topK(topK)
                .build();
        return retrieve(req);
    }

    /**
     * 根据自然语言 Query 检索（支持扩展参数）
     *
     * @param retrieveParam 检索请求参数
     * @return 按相似度倒序的命中块列表
     */
    List<RetrievedChunk> retrieve(RetrieveRequest retrieveParam);

    /**
     * 根据预计算向量直接检索（query embedding 已有时复用，避免重复嵌入）
     * <p>
     * 调用方负责保证向量维度与向量库 schema 一致；实现不得修改传入向量
     *
     * @param vector        查询向量
     * @param retrieveParam 检索请求参数
     * @return 按相似度排序的命中块列表
     */
    List<RetrievedChunk> retrieveByVector(float[] vector, RetrieveRequest retrieveParam);

    /**
     * 根据自然语言 Query 生成并归一化查询向量
     *
     * @param query 用户自然语言问题
     * @return 最终用于向量库查询的归一化向量
     */
    float[] embedAndNormalize(String query);

    /**
     * 是否支持一次查询跨多个 collection 过滤
     * <p>
     * - true：调用方用一次 {@link #retrieveByVector} 带总预算跨库召回（PG 单表按列过滤 / Milvus 共享库按标量过滤）
     * - false：调用方退化为逐库并行 fan-out，每库各取总预算后统一截断
     * 两个分支「预算即总量」语义一致，新接入后端不覆写本方法只影响取数效率、不改变召回口径
     */
    default boolean supportsGlobalRetrieval() {
        return false;
    }
}
```

### 4.5 `rag/core/vector/PgVectorRetrieverService.java`（新建）

路径：`src/main/java/org/example/testrag/rag/core/vector/PgVectorRetrieverService.java`

```java
package org.example.testrag.rag.core.vector;

import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.rag.core.retrieval.RetrieveRequest;
import org.example.testrag.rag.infra.embedding.EmbeddingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

/**
 * pgvector 向量检索实现（读侧）
 * <p>
 * 与写侧 {@link PgVectorStoreService} 共用表 t_knowledge_vector、共用后端开关 rag.vector.type=pg。
 * 单库 / 多库都走一条 collection_name IN (...) 的 SQL，LIMIT 是整个范围的总 TopK。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "rag.vector.type", havingValue = "pg")
public class PgVectorRetrieverService implements VectorRetrieverService {

    private final JdbcTemplate jdbcTemplate;
    private final EmbeddingService embeddingService;

    @Override
    public List<RetrievedChunk> retrieve(RetrieveRequest request) {
        float[] vector = embedAndNormalize(request.getQuery());
        return retrieveByVector(vector, request);
    }

    @Override
    public List<RetrievedChunk> retrieveByVector(float[] vector, RetrieveRequest request) {
        List<String> collectionNames = request.getEffectiveCollectionNames();
        if (collectionNames.isEmpty()) {
            return List.of();
        }
        // 单个或多个逻辑库都通过一条 SQL 过滤，LIMIT 是整个范围的总 TopK
        return queryByCollections(vector, collectionNames, request.getTopK());
    }

    @Override
    public float[] embedAndNormalize(String query) {
        return normalize(toArray(embeddingService.embed(query)));
    }

    @Override
    public boolean supportsGlobalRetrieval() {
        return true;
    }

    /**
     * 在指定 collection 范围内执行一次向量相似度检索
     * <p>
     * 单库与全局共用此方法：单库传单元素列表，全局传多元素列表
     */
    private List<RetrievedChunk> queryByCollections(float[] vector, List<String> collectionNames, int limit) {
        // 提升召回率；迭代扫描保证过滤后仍能填满 LIMIT，消除过滤向量检索的召回悬崖（pgvector >= 0.8）
        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        jdbcTemplate.execute("SET hnsw.ef_search = 200");
        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        jdbcTemplate.execute("SET hnsw.iterative_scan = relaxed_order");

        String vectorLiteral = toVectorLiteral(vector);
        String placeholders = collectionNames.stream().map(c -> "?").collect(Collectors.joining(", "));

        Object[] args = new Object[collectionNames.size() + 3];
        args[0] = vectorLiteral;
        for (int i = 0; i < collectionNames.size(); i++) {
            args[i + 1] = collectionNames.get(i);
        }
        args[collectionNames.size() + 1] = vectorLiteral;
        args[collectionNames.size() + 2] = limit;

        // 余弦距离 <=>：score = 1 - distance；docId / chunkIndex / docName 由后续元数据富化阶段补齐
        // noinspection SqlDialectInspection,SqlNoDataSourceInspection
        return jdbcTemplate.query(
                "SELECT id, content, collection_name, 1 - (embedding <=> ?::vector) AS score "
                        + "FROM t_knowledge_vector WHERE collection_name IN (" + placeholders + ") "
                        + "ORDER BY embedding <=> ?::vector LIMIT ?",
                (rs, rowNum) -> RetrievedChunk.builder()
                        .id(rs.getString("id"))
                        .text(rs.getString("content"))
                        .collectionName(rs.getString("collection_name"))
                        .score(rs.getFloat("score"))
                        .build(),
                args
        );
    }

    /**
     * L2 归一化，配合余弦距离算子；零向量原样返回
     */
    private float[] normalize(float[] vector) {
        float norm = 0;
        for (float v : vector) {
            norm += v * v;
        }
        norm = (float) Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < vector.length; i++) {
                vector[i] /= norm;
            }
        }
        return vector;
    }

    private float[] toArray(List<Float> list) {
        float[] arr = new float[list.size()];
        for (int i = 0; i < list.size(); i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }

    private String toVectorLiteral(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append(embedding[i]);
        }
        return sb.append("]").toString();
    }
}
```

> （`retrieveByVector` 不修改入参向量之外的状态；归一化仅作用于 `embedAndNormalize` 产出的查询向量。）

### 4.6 编译验证

```powershell
cd E:\IdeaProjects\testrag\backend
.\mvnw.cmd -DskipTests compile
```

预期 `BUILD SUCCESS`。

---

## §5 配置与依赖

- **无新增 Maven 依赖**：hutool（`StrUtil`/`DigestUtil`）、spring-jdbc（`JdbcTemplate`）、Lombok 均已具备。
- **无新增配置**：`rag.vector.type=pg` 已被写侧使用；Embedding 默认模型配置沿用 6.3。
- **无建表 / 改表**：读侧只查现有 `t_knowledge_vector`。
- **Bean 装配**：`PgVectorRetrieverService` 与写侧同条件装配；应用启动后容器内应同时存在 `VectorStoreService`（写）与 `VectorRetrieverService`（读）两个 bean。

---

## §6 验收步骤

1. **编译**：`.\mvnw.cmd -DskipTests compile` → BUILD SUCCESS。
2. **启动装配**：应用正常启动，日志无 Bean 缺失 / 条件装配冲突；容器内存在 `PgVectorRetrieverService`（可在启动日志或调试器确认 `VectorRetrieverService` 可注入）。
3. **数据前提**：库中已有至少一个成功分块的知识库文档（6.4 链路写入的 `t_knowledge_vector` 行）。记下其 `collection_name`。
4. **SQL 口径手工核对**（验证距离算子与排序，不依赖 Java）：
   ```sql
   SELECT id, collection_name,
          1 - (embedding <=> (SELECT embedding FROM t_knowledge_vector LIMIT 1)) AS score
   FROM t_knowledge_vector
   WHERE collection_name = '<上一步的 collection_name>'
   ORDER BY embedding <=> (SELECT embedding FROM t_knowledge_vector LIMIT 1)
   LIMIT 5;
   ```
   预期：首行 score≈1（与自己最相似），分数降序、均为有限值。
5. **HNSW 参数可设**（确认 pgvector ≥ 0.8，避免运行期 SET 报错）：
   ```sql
   SET hnsw.ef_search = 200;
   SET hnsw.iterative_scan = relaxed_order;
   ```
   两条均不报错即通过；若第二条报「unrecognized parameter」，说明 pgvector 版本过低，需升级到 ≥ 0.8（此时联系运维，不要自行删掉该 SET）。
6. **接口一致性走查（静态）**：确认没有任何类在本阶段调用 `VectorRetrieverService`（当前无调用方为预期）；它将在 7.2 检索通道阶段被 `VectorSearchChannel` 注入。

---

## §7 完成边界与后续

**本阶段完成即**：RAG 问答链路的「读」地基就位——给定问题与知识库 collection，可拿回按余弦倒序的相关块；与 6.3 写侧形成完整的向量「写入 → 检索」闭环（暂不含富化/融合/重排）。

**本阶段明确不含（留待 7.x）**：
- **docId / chunkIndex / docName 元数据富化**（`MetadataEnrichmentPostProcessor`）。
- **检索通道抽象与多通道引擎**：`SearchChannel` / `VectorSearchChannel` / `SearchContext` / `SearchChannelResult` / `ChunkRanking` / `ScopeQuota`，以及 `MultiChannelRetrievalEngine`。
- **意图作用域**：`RetrievalScope` / `RetrievalScopeResolver` / `KbCollectionProvider`（依赖意图树 `t_intent_node` 与 intent 包）——这是通道层的前置，7.2 需先评估是否带一个最小意图树。
- **后处理**：RRF 融合（`FusionPostProcessor`）、重排（`RerankPostProcessor`，需 rerank 模型客户端）、去重、通道归因。
- **其它通道**：关键词（需 ES，testrag 无）、图谱（需 graph 包）、联网检索（WebSearchChannel）。
- **查询改写、上下文组装、MCP、对话记忆、流式问答、trace**：均为更后阶段。

**建议下一阶段（7.2）方向**：检索通道抽象 + `VectorSearchChannel` 单通道跑通，作用域先做「全局（跨全部有效库）」简化分支，把意图树定向作用域作为 7.3；这样能用最小依赖先打通「问题 → 向量召回 → 块列表」的端到端取数，再逐步叠加意图与融合重排。
