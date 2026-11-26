# 阶段 6.4 摄取内核（Ingestion Kernel）执行提示词

> 复刻蓝本：`E:\IdeaProjects\ragent`（包根 `com.nageoffer.ai.ragent`，多 module）
> 目标工程：`E:\IdeaProjects\testrag\backend`（单 module，包根 `org.example.testrag`）
> 本文件自包含：所有源码已内联，无需再查阅蓝本或其它参考文件。
> 编译：`cd E:\IdeaProjects\testrag\backend; .\mvnw.cmd -DskipTests compile`
> 本阶段**只交付 6.4 摄取内核 + 文档「开始分块」（功能13）链路**，不含功能12 启用/禁用、不含 6.6 调度、不含 Pipeline 数据通道。

---

## §0 硬约束与复刻约定（逐条遵守）

1. **删 License 头**：每个文件直接以 `package` 开头，不保留 Apache License 注释块。
2. **包名替换**：`com.nageoffer.ai.ragent.*` → `org.example.testrag.*`。
3. **异常替换**：`framework.exception.ServiceException|ClientException` → `common.convention.exception.ServiceException|ClientException`。
4. **返回结构**：`framework.web.Results` → `common.convention.result.Results`；统一返回 `Result`/`Results`。
5. **永久忽略审计**：`@LogRecord`、`bizChangeLogContext`、`audit` 包一律**不引入**。
   - 但 `bizChangeLogContext.skip()` 承担的是"提前返回"控制流，本阶段无此分支，**无需替代**。
6. **不简化**守卫 / 校验 / 事务，保留蓝本注释里的设计理由。
7. **分层与约定**（与 testrag 现状一致）：
   - controller / service(impl) / dao(entity,mapper) / controller.vo|request
   - 逻辑删除 `deleted` 配 `@TableLogic`；MyBatis-Plus 3.5.14 自动填充 `createTime/updateTime`
   - 可选依赖用 `ObjectProvider.getIfAvailable()` 惰性解析（本阶段不涉及）
8. **不要新增无关代码**，不要顺手重构 6.1/6.2/6.3/页面3 已交付的文件。

### 关键差异（testrag 与蓝本不同，必须按 testrag 现状写）

| 项 | 蓝本 ragent | testrag 现状（本阶段按此写） |
|---|---|---|
| `IngestionSpec` / `ChunkBudget` / `ParseProfile` 位置 | `core.ingest` 包内 | **在 `org.example.testrag.knowledge.ingestion` 包内**（6.2 已落地）。故 `IngestionKernel.run` 的 `spec` 参数类型是 `org.example.testrag.knowledge.ingestion.IngestionSpec` |
| `VectorStoreService.indexDocumentChunks` | 入参含 `VectorSpaceId` | testrag 版签名 `(String partition, String docId, List<EmbeddedChunk>)`（见 `VectorChunkSink`，已落地，**不改**） |
| 调度服务 `scheduleService` | `KnowledgeDocumentScheduleService.upsertSchedule/deleteByDocId` | **6.6 未落地** → 本阶段用 `// TODO [阶段6.6]` 标注跳过，不新建 |
| Pipeline 数据通道 | `IngestionPipelineService`/`IngestionEngine` | **未落地** → 入口 `resolveProcessModeConfig` 已拒绝 PIPELINE（见 testrag 现有实现），`runChunkTask` 内保留 PIPELINE 显式失败分支（仅记录 failed 日志） |
| 审计 `@LogRecord` | 全部方法带 | **一律不引入** |

---

## §1 本阶段目标与层职责

交付「identity → parse → chunk → embed → index」五步唯一摄取骨架，并把知识库文档「开始分块」异步链路接通。

- **内核（`core.ingest`）**：固定五步，调用方不可跳过 / 换序 / 替换；不收 MIME、不碰任务状态与摄取日志。
- **关系库落点（`knowledge.sink`）**：`ChunkSink` 实现，负责把块写进 `t_knowledge_chunk`（展示文本 + 向量文本一并落库）。
- **MQ 事务消息三件套（`knowledge.mq`）**：生产者（既有 `MessageQueueProducer`）→ half 消息本地事务（置 RUNNING）→ 回查器（查状态判断提交）→ 消费者（调 `executeChunk`）。
- **服务编排（`KnowledgeDocumentServiceImpl`）**：`startChunk`（校验 + 发事务消息，立即返回）、`executeChunk`（消费侧执行 `runChunkTask` 并维护状态机 + 写入分块日志）。
- **控制层**：新增 `POST /knowledge-base/docs/{doc-id}/chunk`。

**五步骨架**：

```
① identity   字节 + 文件名 ──▶ MIME          全链路唯一一次
② parse      (MIME × 档位) ──▶ List<Block>
③ chunk      Block 类型 → chunker + 预算 ──▶ List<Chunk>
④ embed      向量化，此处校验维度
⑤ index      ChunkSink 扇出，事务边界在此（ChunkIndexWriter 内）
```

---

## §2 现状盘点与决策点

### 2.1 testrag 已存在（**直接复用，不要重写**）

- `core/ingest/`：`DocumentRef`、`VectorTarget`、`sink/ChunkSink`、`sink/ChunkIndexWriter`、`embed/ChunkEmbeddingService`
- `core/chunk/`：`ChunkingService`、`model/{Chunk,EmbeddedChunk,...}`
- `core/parser/`：`registry/ParserRegistry`（`require(mime, profile)` / `canParse(mime)`）、`mime/MimeTypeDetector.detect(bytes, filename)`、各 `DocumentParser`
- `rag/core/vector/sink/VectorChunkSink`（已 `implements ChunkSink`，`@Order(LOWEST_PRECEDENCE)`）
- `rag/infra/token/TokenCounterService`（`Integer countTokens(String)`）
- `knowledge/ingestion/`：`IngestionSpec`、`ChunkBudget`、`ParseProfile`、`IngestionSpecCodec`
- `knowledge/support/VectorTargetResolver`
- `knowledge/dao/`：`KnowledgeDocumentDO`、`KnowledgeChunkDO`、`KnowledgeDocumentChunkLogDO` + 各 Mapper
- `common/mq/`：`MessageQueueProducer.sendInTransaction(...)`、`MessageWrapper`、`DelegatingTransactionListener`、`TransactionChecker`
- `knowledge/mq/`：`KnowledgeBaseCleanupConsumer` + `KnowledgeBaseCleanupTransactionChecker`（**本阶段 MQ 三件套的写法范本**）
- `common/context/{UserContext, LoginUser}`（`LoginUser` 有 `@Builder`）

### 2.2 testrag 待建（本阶段交付）

- `core/ingest/IngestionKernel`、`IngestionOutcome`、`DefaultIngestionKernel`
- `knowledge/sink/RelationalChunkSink`
- `knowledge/mq/event/KnowledgeDocumentChunkEvent`、`knowledge/mq/KnowledgeDocumentChunkConsumer`、`knowledge/mq/KnowledgeDocumentChunkTransactionChecker`
- **改** `knowledge/service/KnowledgeDocumentService`（+`startChunk`/`executeChunk`）
- **改** `knowledge/service/impl/KnowledgeDocumentServiceImpl`（+依赖字段 + 上述方法 + `runChunkTask` 及私有辅助 + upload 前置拦截 + delete 级联收尾）
- **改** `knowledge/controller/KnowledgeDocumentController`（+ `POST .../chunk`）

### 2.3 决策点（已定，按此执行）

- **D1** 调度缺失：`startChunk` 本地事务里去掉了蓝本的 `scheduleService.upsertSchedule(documentDO)`，替换为 `// TODO [阶段6.6]`。
- **D2** Pipeline：入口已拒绝，`runChunkTask` 内仍保留 `PIPELINE` 显式抛错分支（使该次执行记一条 `failed` 日志，不静默降级）。
- **D3** 关系库落点顺序：`RelationalChunkSink` 用 `@Order(Ordered.HIGHEST_PRECEDENCE)`，先关系库后向量。
- **D4** MQ 命名：沿用蓝本 `knowledge-document-chunk_topic${unique-name:}` / `knowledge-document-chunk_cg${unique-name:}`（与既有 cleanup topic 命名风格一致）。
- **D5** 顺带收尾（依赖已就绪，属同一链路）：
  - upload 里的 `parserRegistry.canParse` 前置拦截 TODO 落实；
  - delete 里的分块日志物理删除 + `chunkIndexWriter.deleteDocument(关系库块 + 向量)` TODO 落实。
  - `toVO` 的 `chunksEdited`、功能12 启用/禁用**仍不在本阶段**，保持 TODO。

---

## §3 文件清单与执行批次

执行顺序：**A → B → C**，每批结束跑一次编译。

| 批次 | 文件 | 动作 |
|---|---|---|
| **A** | `core/ingest/IngestionKernel.java` | 新建 |
| A | `core/ingest/IngestionOutcome.java` | 新建 |
| A | `core/ingest/DefaultIngestionKernel.java` | 新建 |
| A | `knowledge/sink/RelationalChunkSink.java` | 新建 |
| **B** | `knowledge/mq/event/KnowledgeDocumentChunkEvent.java` | 新建 |
| B | `knowledge/mq/KnowledgeDocumentChunkConsumer.java` | 新建 |
| B | `knowledge/mq/KnowledgeDocumentChunkTransactionChecker.java` | 新建 |
| **C** | `knowledge/service/KnowledgeDocumentService.java` | 编辑（+2 方法声明） |
| C | `knowledge/service/impl/KnowledgeDocumentServiceImpl.java` | 编辑（全文替换，见 §4.9） |
| C | `knowledge/controller/KnowledgeDocumentController.java` | 编辑（+1 端点） |

> 注意：**Batch A 完成后无任何现存调用方会走 `ChunkIndexWriter`**（已核对：全仓 `ChunkIndexWriter` 仅被它将新建的 `DefaultIngestionKernel` 使用），故新增 `RelationalChunkSink` 不会影响页面3 单块增删的既有行为。

---

## §4 完整源码

### 4.1 `core/ingest/IngestionKernel.java`（新建）

```java
package org.example.testrag.core.ingest;

import org.example.testrag.knowledge.ingestion.IngestionSpec;

/**
 * 摄取内核：固定五步骨架，调用方不可跳过、不可换序、不可替换
 * <pre>
 *   ① identity   字节 + 文件名 ──▶ MIME          全链路唯一一次，无入参可传错
 *   ② parse      (MIME × 档位) ──▶ List&lt;Block&gt;
 *   ③ chunk      Block 类型 → chunker + 预算 ──▶ List&lt;Chunk&gt;
 *   ④ embed      向量化，此处校验维度
 *   ⑤ index      ChunkSink 扇出，事务边界在此
 * </pre>
 * 取数是内核之前的事；任务状态流转与摄取日志归外层
 */
public interface IngestionKernel {

    /**
     * 执行一次完整摄取：解析 → 分块 → 向量化 → 落库
     *
     * @param doc    文档身份，决定资产归属与落库归属
     * @param bytes  文件字节
     * @param spec   文档级配置：解析档位 + 分块预算
     * @param target 向量落点：逻辑分区 + 嵌入模型 + 维度
     * @return 摄取结果
     */
    IngestionOutcome run(DocumentRef doc,
                         byte[] bytes,
                         IngestionSpec spec,
                         VectorTarget target);
}
```

### 4.2 `core/ingest/IngestionOutcome.java`（新建）

```java
package org.example.testrag.core.ingest;

import org.example.testrag.core.chunk.model.Chunk;

import java.util.List;

/**
 * 摄取结果：块数、耗时、命中的解析器，够外层写摄取日志与更新统计
 * <p>
 * 只到 {@link Chunk} 为止，向量已由内核写进各索引后端，不再随结果传出一份
 *
 * @param mimeType   识别出的真实 MIME
 * @param parserType 实际命中的解析器类型
 * @param blockCount 解析产出的 Block 数量
 * @param chunks     最终落库的块
 * @param timings    各阶段耗时
 */
public record IngestionOutcome(
        String mimeType,
        String parserType,
        int blockCount,
        List<Chunk> chunks,
        IngestionTimings timings
) {

    public IngestionOutcome {
        chunks = chunks == null ? List.of() : List.copyOf(chunks);
        timings = timings == null ? IngestionTimings.zero() : timings;
    }

    public int chunkCount() {
        return chunks.size();
    }

    /**
     * 各阶段耗时（毫秒）：解析含类型识别，分块含 Block / Chunk 两层插槽加工
     */
    public record IngestionTimings(long parseMillis, long chunkMillis, long embedMillis, long indexMillis) {

        public static IngestionTimings zero() {
            return new IngestionTimings(0, 0, 0, 0);
        }
    }
}
```

### 4.3 `core/ingest/DefaultIngestionKernel.java`（新建）

```java
package org.example.testrag.core.ingest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.core.chunk.ChunkingService;
import org.example.testrag.core.chunk.model.Chunk;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.embed.ChunkEmbeddingService;
import org.example.testrag.core.ingest.sink.ChunkIndexWriter;
import org.example.testrag.core.parser.DocumentParser;
import org.example.testrag.core.parser.mime.MimeTypeDetector;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.core.parser.registry.ParserRegistry;
import org.example.testrag.knowledge.ingestion.IngestionSpec;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 摄取内核默认实现：固定五步骨架，全文唯一一条摄取执行序列
 * <p>
 * 入口不收 MIME 也不收嵌入模型，任务状态与摄取日志一概不碰
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DefaultIngestionKernel implements IngestionKernel {

    /**
     * 解析器 options 键：原始文件名，写进块来源信息
     */
    private static final String OPT_SOURCE_FILE = "sourceFile";

    /**
     * 解析器 options 键：文档 ID，决定图片资产的归属目录 {@code assets/{docId}/...}
     */
    private static final String OPT_DOCUMENT_ID = "documentId";

    private final ParserRegistry parserRegistry;
    private final ChunkingService chunkingService;
    private final ChunkEmbeddingService chunkEmbeddingService;
    private final ChunkIndexWriter chunkIndexWriter;

    @Override
    public IngestionOutcome run(DocumentRef doc,
                                byte[] bytes,
                                IngestionSpec spec,
                                VectorTarget target) {
        if (bytes == null || bytes.length == 0) {
            throw new ClientException("文件内容为空：docId=" + doc.docId());
        }
        IngestionSpec effectiveSpec = spec == null ? IngestionSpec.defaults() : spec;

        // ① identity：全链路唯一一次类型识别
        String mimeType = MimeTypeDetector.detect(bytes, doc.filename());
        if (!StringUtils.hasText(mimeType)) {
            throw new ClientException("无法识别文件类型：docId=" + doc.docId() + ", filename=" + doc.filename());
        }

        // ② parse：(MIME × 档位) → 解析器
        long parseStart = System.currentTimeMillis();
        DocumentParser parser = parserRegistry.require(mimeType, effectiveSpec.parseProfile());
        ParsedDocument parsed = parser.parseStructured(bytes, mimeType, parserOptions(doc));
        List<Block> blocks = parsed.blocks() == null ? List.of() : parsed.blocks();
        long parseMillis = System.currentTimeMillis() - parseStart;
        log.info("摄取-解析完成 docId={} mime={} 档位={} 解析器={} blocks={}",
                doc.docId(), mimeType, effectiveSpec.parseProfile().getCode(), parser.getParserType(), blocks.size());

        // ③ chunk：Block 类型 → chunker + 预算
        long chunkStart = System.currentTimeMillis();
        List<Chunk> chunks = chunkingService.chunk(blocks, effectiveSpec.budget());
        long chunkMillis = System.currentTimeMillis() - chunkStart;

        if (chunks.isEmpty()) {
            throw new ClientException("分块结果为空：docId=" + doc.docId() + ", mime=" + mimeType);
        }

        // ④ embed：模型与维度都来自落点，此处校验维度
        long embedStart = System.currentTimeMillis();
        List<EmbeddedChunk> embedded = chunkEmbeddingService.embed(chunks, target);
        long embedMillis = System.currentTimeMillis() - embedStart;

        // ⑤ index：扇出到全部落点，事务边界在写入器内
        long indexStart = System.currentTimeMillis();
        chunkIndexWriter.replaceDocument(target, doc, embedded);
        long indexMillis = System.currentTimeMillis() - indexStart;

        return new IngestionOutcome(mimeType, parser.getParserType(), blocks.size(), chunks,
                new IngestionOutcome.IngestionTimings(parseMillis, chunkMillis, embedMillis, indexMillis));
    }

    /**
     * 组装解析器入参：docId 必须传，解析器用它给图片资产命名，漏传则资产与文档失联
     */
    private Map<String, Object> parserOptions(DocumentRef doc) {
        Map<String, Object> options = new HashMap<>();
        if (StringUtils.hasText(doc.filename())) {
            options.put(OPT_SOURCE_FILE, doc.filename());
        }
        options.put(OPT_DOCUMENT_ID, doc.docId());
        return options;
    }
}
```

### 4.4 `knowledge/sink/RelationalChunkSink.java`（新建）

```java
package org.example.testrag.knowledge.sink;

import cn.hutool.crypto.SecureUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.DocumentRef;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.core.ingest.sink.ChunkSink;
import org.example.testrag.knowledge.dao.entity.KnowledgeChunkDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeChunkMapper;
import org.example.testrag.rag.infra.token.TokenCounterService;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 关系库落点：写 {@code t_knowledge_chunk}，展示文本与向量文本一并落库
 * <p>
 * {@code embedding_text} 落库不是为了展示：它让换嵌入模型时可以直接重嵌入而不必重新解析（省掉版面
 * 解析与视觉模型的重复成本），也让人工编辑单块后能正确重算向量文本
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RelationalChunkSink implements ChunkSink {

    private final KnowledgeChunkMapper chunkMapper;
    private final TokenCounterService tokenCounterService;

    @Override
    public void replaceDocument(VectorTarget target, DocumentRef doc, List<EmbeddedChunk> chunks) {
        deleteDocument(target, doc);
        if (chunks.isEmpty()) {
            return;
        }
        String username = UserContext.getUsername();
        List<KnowledgeChunkDO> rows = new ArrayList<>(chunks.size());
        for (EmbeddedChunk chunk : chunks) {
            String content = chunk.content();
            rows.add(KnowledgeChunkDO.builder()
                    .id(chunk.chunkId())
                    .kbId(doc.kbId())
                    .docId(doc.docId())
                    .chunkIndex(chunk.index())
                    .content(content)
                    .contentHash(SecureUtil.sha256(content))
                    .charCount(content.length())
                    .tokenCount(StringUtils.hasText(content) ? tokenCounterService.countTokens(content) : 0)
                    .embeddingText(chunk.embeddingText())
                    .enabled(1)
                    .createdBy(username)
                    .updatedBy(username)
                    .build());
        }
        chunkMapper.insert(rows);
        log.debug("关系库块写入完成 docId={} 块数={}", doc.docId(), rows.size());
    }

    @Override
    public void deleteDocument(VectorTarget target, DocumentRef doc) {
        chunkMapper.delete(new LambdaQueryWrapper<KnowledgeChunkDO>()
                .eq(KnowledgeChunkDO::getDocId, doc.docId()));
    }
}
```

### 4.5 `knowledge/mq/event/KnowledgeDocumentChunkEvent.java`（新建）

```java
package org.example.testrag.knowledge.mq.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 文档分块任务事件
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeDocumentChunkEvent implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 文档 ID
     */
    private String docId;

    /**
     * 知识库 ID
     */
    private String kbId;

    /**
     * 操作人
     */
    private String operator;
}
```

### 4.6 `knowledge/mq/KnowledgeDocumentChunkConsumer.java`（新建）

```java
package org.example.testrag.knowledge.mq;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.example.testrag.common.context.LoginUser;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.mq.MessageWrapper;
import org.example.testrag.knowledge.mq.event.KnowledgeDocumentChunkEvent;
import org.example.testrag.knowledge.service.KnowledgeDocumentService;
import org.springframework.stereotype.Component;

/**
 * 文档分块任务 MQ 消费者
 * 负责异步执行耗时的文本提取、分块、向量嵌入及写库操作
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = "knowledge-document-chunk_topic${unique-name:}",
        consumerGroup = "knowledge-document-chunk_cg${unique-name:}"
)
public class KnowledgeDocumentChunkConsumer implements RocketMQListener<MessageWrapper<KnowledgeDocumentChunkEvent>> {

    private final KnowledgeDocumentService documentService;

    @Override
    public void onMessage(MessageWrapper<KnowledgeDocumentChunkEvent> message) {
        KnowledgeDocumentChunkEvent event = message.getBody();

        log.info("[消费者] 开始消费文档分块任务，docId={}, keys={}", event.getDocId(), message.getKeys());

        // MQ 线程没有请求上下文，回填操作人供落库的 createdBy/updatedBy 使用
        UserContext.set(LoginUser.builder().username(event.getOperator()).build());
        try {
            documentService.executeChunk(event.getDocId());
        } finally {
            UserContext.clear();
        }
    }
}
```

### 4.7 `knowledge/mq/KnowledgeDocumentChunkTransactionChecker.java`（新建）

```java
package org.example.testrag.knowledge.mq;

import cn.hutool.json.JSONUtil;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.mq.MessageWrapper;
import org.example.testrag.common.mq.producer.DelegatingTransactionListener;
import org.example.testrag.common.mq.producer.TransactionChecker;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.enums.DocumentStatus;
import org.example.testrag.knowledge.mq.event.KnowledgeDocumentChunkEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 文档分块事务消息回查器
 * <p>
 * 按 topic 注册，Broker 回查时可路由到任意实例，通过查询 DB 中文档状态判断本地事务是否已提交
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeDocumentChunkTransactionChecker implements TransactionChecker {

    private final KnowledgeDocumentMapper documentMapper;
    private final DelegatingTransactionListener transactionListener;

    @Value("knowledge-document-chunk_topic${unique-name:}")
    private String chunkTopic;

    @PostConstruct
    public void init() {
        transactionListener.registerChecker(chunkTopic, this);
    }

    @Override
    public boolean check(MessageWrapper<?> message) {
        log.info("[事务回查] 文档分块，消息体：{}", JSONUtil.toJsonStr(message));

        KnowledgeDocumentChunkEvent event = (KnowledgeDocumentChunkEvent) message.getBody();
        String docId = event.getDocId();
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);

        // 本地事务把文档置为 RUNNING 即视为已提交；查不到（已删）或非 RUNNING 则回滚消息
        return documentDO != null
                && DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus());
    }
}
```

### 4.8 `knowledge/service/KnowledgeDocumentService.java`（编辑：新增 2 个方法声明）

在 `upload(...)` 声明之后、`delete(String docId)` 之前插入：

```java
    /**
     * 开始文档分片处理（校验状态并发送 MQ 消息，立即返回）
     *
     * @param docId 文档 ID
     */
    void startChunk(String docId);

    /**
     * 执行文档分块（由 MQ 消费者调用）
     * 读取文件 → 完整摄取（解析/分块/向量化/落库）→ 维护状态机与分块日志
     *
     * @param docId 文档 ID
     */
    void executeChunk(String docId);
```

（其余方法声明保持不变。）

### 4.9 `knowledge/service/impl/KnowledgeDocumentServiceImpl.java`（编辑：全文替换为下述内容）

> 相对现有文件的改动：① 新增 6 个依赖字段 + `chunkTopic`；② upload 补 `parserRegistry.canParse` 前置拦截；③ delete 补分块日志删除 + `chunkIndexWriter.deleteDocument` 级联；④ 新增 `startChunk`/`executeChunk`/`runChunkTask` 及私有辅助。除 import 相应补齐外，未改动既有方法语义。

```java
package org.example.testrag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.common.mq.producer.MessageQueueProducer;
import org.example.testrag.core.ingest.DocumentRef;
import org.example.testrag.core.ingest.IngestionKernel;
import org.example.testrag.core.ingest.IngestionOutcome;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.core.ingest.sink.ChunkIndexWriter;
import org.example.testrag.core.parser.registry.ParserRegistry;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentPageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUpdateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUploadRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentChunkLogVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentSearchVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentVO;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentChunkLogDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentChunkLogMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.enums.DocumentStatus;
import org.example.testrag.knowledge.enums.ProcessMode;
import org.example.testrag.knowledge.enums.SourceType;
import org.example.testrag.knowledge.ingestion.IngestionSpec;
import org.example.testrag.knowledge.ingestion.IngestionSpecCodec;
import org.example.testrag.knowledge.mq.event.KnowledgeDocumentChunkEvent;
import org.example.testrag.knowledge.service.KnowledgeDocumentService;
import org.example.testrag.knowledge.support.VectorTargetResolver;
import org.example.testrag.rag.dto.StoredFileDTO;
import org.example.testrag.rag.service.FileStorageService;
import org.example.testrag.rag.util.DisplayType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库文档服务实现
 * <p>含 Page2 文档 CRUD 与阶段 6.4 的「开始分块」异步链路
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeDocumentServiceImpl implements KnowledgeDocumentService {

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final IngestionSpecCodec ingestionSpecCodec;
    private final FileStorageService fileStorageService;
    private final KnowledgeDocumentChunkLogMapper chunkLogMapper;
    private final ParserRegistry parserRegistry;
    private final IngestionKernel ingestionKernel;
    private final ChunkIndexWriter chunkIndexWriter;
    private final VectorTargetResolver vectorTargetResolver;
    private final MessageQueueProducer messageQueueProducer;
    private final TransactionOperations transactionOperations;

    @Value("knowledge-document-chunk_topic${unique-name:}")
    private String chunkTopic;

    @Override
    public IPage<KnowledgeDocumentVO> page(String kbId, KnowledgeDocumentPageRequest requestParam) {
        // requestParam 继承 Page，直接作为分页参数传入
        // deleted 条件由 MyBatis-Plus 逻辑删除自动追加，无需手写
        LambdaQueryWrapper<KnowledgeDocumentDO> queryWrapper = Wrappers.lambdaQuery(KnowledgeDocumentDO.class)
                .eq(KnowledgeDocumentDO::getKbId, kbId)
                .like(requestParam.getKeyword() != null && !requestParam.getKeyword().isBlank(),
                        KnowledgeDocumentDO::getDocName, requestParam.getKeyword())
                .eq(requestParam.getStatus() != null && !requestParam.getStatus().isBlank(),
                        KnowledgeDocumentDO::getStatus, requestParam.getStatus())
                .orderByDesc(KnowledgeDocumentDO::getCreateTime);

        Page<KnowledgeDocumentDO> page = new Page<>(requestParam.getCurrent(), requestParam.getSize());
        return documentMapper.selectPage(page, queryWrapper)
                .convert(this::toVO);
    }

    @Override
    public KnowledgeDocumentVO get(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }
        return toVO(documentDO);
    }

    @Override
    public String preview(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }
        // 展示类型判定：仅 markdown 走文本预览，其余（PDF/图片等）由源文件端点直出
        if (DisplayType.from(documentDO.getFileType()) != DisplayType.MARKDOWN) {
            throw new ClientException("仅支持预览 markdown 格式文档");
        }
        try (InputStream in = fileStorageService.openStream(documentDO.getFileUrl())) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (ClientException e) {
            throw e;
        } catch (Exception e) {
            throw new ClientException("读取文档内容失败: " + e.getMessage());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeDocumentVO upload(String kbId, KnowledgeDocumentUploadRequest requestParam, MultipartFile file) {
        // 知识库存在校验
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(kbId);
        if (kbDO == null) {
            throw new ClientException("知识库不存在");
        }

        SourceType sourceType = SourceType.normalize(requestParam.getSourceType());
        // 来源+调度校验（file 类型跳过 schedule，URL 本版暂不支持）
        validateSourceAndSchedule(sourceType, requestParam);
        // 摄取配置校验前置到第一个副作用前：一旦落了对象再抛异常，存储里就留下孤儿文件
        ProcessModeConfig modeConfig = resolveProcessModeConfig(requestParam);
        // 落对象存储（FILE 分支）+ 类型检测
        StoredFileDTO stored = resolveStoredFile(kbDO.getCollectionName(), sourceType,
                requestParam.getSourceLocation(), file);

        // 前置拦截：与分块阶段同一套 MIME 路由，无解析器的类型直接拒绝，不落库不发 MQ；
        // 此时对象已落盘，拒绝前一并回收，避免存储里留下孤儿
        if (!parserRegistry.canParse(stored.getMimeType())) {
            fileStorageService.deleteByUrl(stored.getUrl());
            throw new ClientException("暂不支持的文件类型：" + stored.getDetectedType());
        }

        KnowledgeDocumentDO documentDO = KnowledgeDocumentDO.builder()
                .kbId(kbId)
                .docName(stored.getOriginalFilename())
                .enabled(1)
                .chunkCount(0)
                .fileUrl(stored.getUrl())
                .fileType(stored.getDetectedType())
                .mimeType(stored.getMimeType())
                .fileSize(stored.getSize())
                .status(DocumentStatus.PENDING.getCode())
                .sourceType(sourceType.getValue())
                .sourceLocation(SourceType.URL == sourceType
                        ? trimToNull(requestParam.getSourceLocation()) : null)
                .scheduleEnabled(isScheduleEnabled(sourceType, requestParam) ? 1 : 0)
                .scheduleCron(isScheduleEnabled(sourceType, requestParam)
                        ? trimToNull(requestParam.getScheduleCron()) : null)
                .processMode(modeConfig.processMode().getValue())
                .ingestionSpec(modeConfig.ingestionSpec())
                .pipelineId(modeConfig.pipelineId())
                .createdBy(UserContext.getUsername())
                .updatedBy(UserContext.getUsername())
                .build();
        documentMapper.insert(documentDO);

        return toVO(documentDO);
    }

    @Override
    public void startChunk(String docId) {
        KnowledgeDocumentDO beforeDO = documentMapper.selectById(docId);
        if (beforeDO == null) {
            throw new ClientException("文档不存在");
        }
        KnowledgeDocumentChunkEvent event = KnowledgeDocumentChunkEvent.builder()
                .docId(docId)
                .operator(UserContext.getUsername())
                .build();

        messageQueueProducer.sendInTransaction(
                chunkTopic,
                docId,
                "文档分块",
                event,
                arg -> {
                    // 条件更新：仅当当前状态不是 RUNNING 时才置 RUNNING，天然拦住并发重复触发；
                    // Wrapper 更新不触发 updateTime 自动填充，显式刷新
                    int updated = documentMapper.update(
                            new LambdaUpdateWrapper<KnowledgeDocumentDO>()
                                    .set(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
                                    .set(KnowledgeDocumentDO::getUpdatedBy, event.getOperator())
                                    .set(KnowledgeDocumentDO::getUpdateTime, new Date())
                                    .eq(KnowledgeDocumentDO::getId, docId)
                                    .ne(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
                    );
                    if (updated == 0) {
                        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
                        if (documentDO == null) {
                            throw new ClientException("文档不存在");
                        }
                        throw new ClientException("文档分块操作正在进行中，请稍后再试");
                    }
                    KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
                    event.setKbId(documentDO.getKbId());
                    // TODO [阶段6.6] scheduleService.upsertSchedule(documentDO) —— 调度模块就绪后补
                }
        );
    }

    @Override
    public void executeChunk(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            log.warn("文档不存在，跳过分块任务, docId={}", docId);
            return;
        }

        runChunkTask(documentDO);
    }

    /**
     * 执行一次完整分块任务：写 running 日志 → 五步摄取 → 成功/失败回填状态与日志
     * <p>全程无事务包裹：摄取是长耗时外部调用，落库事务边界在 {@link ChunkIndexWriter} 内部
     */
    private void runChunkTask(KnowledgeDocumentDO documentDO) {
        String docId = documentDO.getId();
        ProcessMode processMode = ProcessMode.normalize(documentDO.getProcessMode());
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        VectorTarget target = vectorTargetResolver.resolve(kbDO);
        IngestionSpec spec = ingestionSpecCodec.read(documentDO.getIngestionSpec());
        DocumentRef doc = documentRef(documentDO);

        KnowledgeDocumentChunkLogDO chunkLog = KnowledgeDocumentChunkLogDO.builder()
                .docId(docId)
                .status(DocumentStatus.RUNNING.getCode())
                .processMode(processMode.getValue())
                .parseProfile(spec.parseProfile().getCode())
                .pipelineId(documentDO.getPipelineId())
                .startTime(new Date())
                .build();
        chunkLogMapper.insert(chunkLog);

        long totalStartTime = System.currentTimeMillis();
        long extractDuration = 0;
        long chunkDuration = 0;
        long embedDuration = 0;
        long persistDuration = 0;

        try {
            // 管道模式暂停服务：数据通道未落地，此处显式失败，不静默改用默认分块配置
            if (ProcessMode.PIPELINE == processMode) {
                throw new ClientException("管道模式暂不可用，请改用直接分块：docId=" + docId);
            }

            IngestionOutcome outcome = ingestionKernel.run(doc, readFileBytes(documentDO), spec, target);
            extractDuration = outcome.timings().parseMillis();
            chunkDuration = outcome.timings().chunkMillis();
            embedDuration = outcome.timings().embedMillis();
            persistDuration = outcome.timings().indexMillis();
            int savedCount = outcome.chunkCount();
            // 回填字节探测出的真实 MIME；展示用的 file_type 仍由扩展名决定，两者互不导出
            refreshMimeType(docId, outcome.mimeType());

            markChunkSucceeded(docId, savedCount);
            long totalDuration = System.currentTimeMillis() - totalStartTime;
            updateChunkLog(chunkLog.getId(), DocumentStatus.SUCCESS.getCode(), savedCount,
                    extractDuration, chunkDuration, embedDuration, persistDuration, totalDuration, null);
        } catch (Exception e) {
            log.error("文档分块任务执行失败：docId={}", docId, e);
            markChunkFailed(docId);
            long totalDuration = System.currentTimeMillis() - totalStartTime;
            updateChunkLog(chunkLog.getId(), DocumentStatus.FAILED.getCode(), 0,
                    extractDuration, chunkDuration, embedDuration, persistDuration, totalDuration, e.getMessage());
        }
    }

    private DocumentRef documentRef(KnowledgeDocumentDO documentDO) {
        return new DocumentRef(documentDO.getId(), documentDO.getKbId(), documentDO.getDocName());
    }

    private void markChunkSucceeded(String docId, int chunkCount) {
        documentMapper.updateById(KnowledgeDocumentDO.builder()
                .id(docId)
                .chunkCount(chunkCount)
                .status(DocumentStatus.SUCCESS.getCode())
                .updatedBy(UserContext.getUsername())
                .build());
    }

    private void markChunkFailed(String docId) {
        // 用独立小事务回填失败状态：外层已吞掉异常，此处若也失败则日志先行、状态尽力
        transactionOperations.executeWithoutResult(status -> {
            KnowledgeDocumentDO update = new KnowledgeDocumentDO();
            update.setId(docId);
            update.setStatus(DocumentStatus.FAILED.getCode());
            update.setUpdatedBy(UserContext.getUsername());
            documentMapper.updateById(update);
        });
    }

    private void refreshMimeType(String docId, String mimeType) {
        if (!StringUtils.hasText(mimeType)) {
            return;
        }
        documentMapper.updateById(KnowledgeDocumentDO.builder().id(docId).mimeType(mimeType).build());
    }

    private byte[] readFileBytes(KnowledgeDocumentDO documentDO) {
        try (InputStream is = fileStorageService.openStream(documentDO.getFileUrl())) {
            return is.readAllBytes();
        } catch (Exception e) {
            throw new ServiceException("读取文件内容失败：docId=" + documentDO.getId());
        }
    }

    private void updateChunkLog(String logId, String status, int chunkCount, long extractDuration,
                                long chunkDuration, long embedDuration, long persistDuration,
                                long totalDuration, String errorMessage) {
        KnowledgeDocumentChunkLogDO update = KnowledgeDocumentChunkLogDO.builder()
                .id(logId)
                .status(status)
                .chunkCount(chunkCount)
                .extractDuration(extractDuration)
                .chunkDuration(chunkDuration)
                .embedDuration(embedDuration)
                .persistDuration(persistDuration)
                .totalDuration(totalDuration)
                .errorMessage(errorMessage)
                .endTime(new Date())
                .build();
        chunkLogMapper.updateById(update);
    }

    /** 来源+调度校验：URL 必填 sourceLocation；schedule 依赖 CronScheduleHelper（6.6）本版跳过 */
    private void validateSourceAndSchedule(SourceType sourceType, KnowledgeDocumentUploadRequest request) {
        String sourceLocation = trimToNull(request.getSourceLocation());
        if (SourceType.URL == sourceType && !StringUtils.hasText(sourceLocation)) {
            throw new ClientException("来源地址不能为空");
        }
        // TODO [阶段6.6] scheduleCron 校验（CronScheduleHelper.isIntervalLessThan）—— 调度模块就绪后补
    }

    /** 处理模式配置解析：CHUNK 用 codec 归一化 ingestionSpec，PIPELINE 桩 */
    private ProcessModeConfig resolveProcessModeConfig(KnowledgeDocumentUploadRequest request) {
        ProcessMode processMode = ProcessMode.normalize(request.getProcessMode());
        if (ProcessMode.CHUNK == processMode) {
            return new ProcessModeConfig(processMode, ingestionSpecCodec.normalize(request.getIngestionSpec()), null);
        }
        // PIPELINE：数据通道模块未就绪
        throw new ClientException("Pipeline 模式暂未实现，数据通道模块未就绪");
    }

    /** 落对象存储：FILE 走 fileStorageService.upload，URL 走 remoteFileFetcher（桩） */
    private StoredFileDTO resolveStoredFile(String collectionName, SourceType sourceType,
                                            String sourceLocation, MultipartFile file) {
        if (SourceType.FILE == sourceType) {
            if (file == null || file.isEmpty()) {
                throw new ClientException("上传文件不能为空");
            }
            return fileStorageService.upload(collectionName, file);
        }
        // URL：远程拉取未就绪
        throw new ClientException("URL 上传暂未实现，远程拉取模块未就绪");
    }

    private boolean isScheduleEnabled(SourceType sourceType, KnowledgeDocumentUploadRequest request) {
        return SourceType.URL == sourceType
                && request.getScheduleEnabled() != null
                && request.getScheduleEnabled();
    }

    /** 去空白后空串转 null（替代 hutool StrUtil.trimToNull，不引入新依赖） */
    private static String trimToNull(String str) {
        if (str == null) {
            return null;
        }
        String trimmed = str.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 处理模式配置（内部 record） */
    private record ProcessModeConfig(ProcessMode processMode, String ingestionSpec, String pipelineId) {
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(String docId, KnowledgeDocumentUpdateRequest requestParam) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }

        // 状态守卫：分块运行中禁止修改，避免与异步分块链路竞态改坏状态机
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块中，无法修改");
        }

        // docName 必填校验
        String docName = requestParam == null ? null : requestParam.getDocName();
        if (!StringUtils.hasText(docName)) {
            throw new ClientException("文档名称不能为空");
        }

        LambdaUpdateWrapper<KnowledgeDocumentDO> updateWrapper = Wrappers.lambdaUpdate(KnowledgeDocumentDO.class)
                .eq(KnowledgeDocumentDO::getId, documentDO.getId())
                .set(KnowledgeDocumentDO::getDocName, docName.trim())
                .set(KnowledgeDocumentDO::getUpdatedBy, UserContext.getUsername());

        // 处理模式切换（传了 processMode 才动）
        if (StringUtils.hasText(requestParam.getProcessMode())) {
            ProcessMode processMode = ProcessMode.normalize(requestParam.getProcessMode());
            updateWrapper.set(KnowledgeDocumentDO::getProcessMode, processMode.getValue());

            if (ProcessMode.CHUNK == processMode) {
                // CHUNK：ingestionSpec 经 codec 校验归一化后落库；pipelineId 清空
                String spec = ingestionSpecCodec.normalize(requestParam.getIngestionSpec());
                // setSql + {0} 占位做参数绑定（防 SQL 注入），CAST AS jsonb 把 text 转 jsonb 列
                updateWrapper.setSql("ingestion_spec = CAST({0} AS jsonb)", spec);
                updateWrapper.set(KnowledgeDocumentDO::getPipelineId, null);
            } else {
                // PIPELINE：数据通道模块未就绪
                throw new ClientException("Pipeline 模式暂未实现，数据通道模块未就绪");
            }
        }

        documentMapper.update(null, updateWrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }

        // 状态守卫：分块运行中禁止删除，避免与异步分块链路竞态
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块中，无法删除");
        }

        // TODO [阶段6.6] scheduleService.deleteByDocId(docId) —— 调度模块就绪后补

        // 分块日志物理删除（无逻辑删除列）
        chunkLogMapper.delete(Wrappers.lambdaQuery(KnowledgeDocumentChunkLogDO.class)
                .eq(KnowledgeDocumentChunkLogDO::getDocId, docId));

        // 逻辑删除（MyBatis-Plus deleteById 配合 @TableLogic 执行 UPDATE set deleted=1）
        documentDO.setDeleted(1);
        documentDO.setUpdatedBy(UserContext.getUsername());
        documentMapper.deleteById(documentDO);

        // 一次调用覆盖全部落点：关系库块与向量都在扇出里，未来加索引后端也自动跟随
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        chunkIndexWriter.deleteDocument(vectorTargetResolver.resolve(kbDO), documentRef(documentDO));

        // best-effort 删对象存储文件，失败只 warn 不阻塞删除事务
        deleteStoredFileQuietly(documentDO);
    }

    /**
     * 尽力删除文档存储文件：空 fileUrl 跳过，异常吞掉只记日志
     * <p>文件清理失败不应回滚 DB 删除（否则删不掉的文档卡死），故放在事务内但自身不抛异常
     */
    private void deleteStoredFileQuietly(KnowledgeDocumentDO documentDO) {
        if (documentDO == null || !StringUtils.hasText(documentDO.getFileUrl())) {
            return;
        }
        try {
            fileStorageService.deleteByUrl(documentDO.getFileUrl());
        } catch (Exception e) {
            log.warn("删除文档存储文件失败, docId={}, fileUrl={}", documentDO.getId(), documentDO.getFileUrl(), e);
        }
    }

    /**
     * DO → VO
     * <p>enabled 从 Integer(0/1) 手动转为 Boolean（与 testrag 现有约定一致）；
     * ingestionSpec 第一版直接透传字符串；chunksEdited 第一版不填充（随页面3 补）
     */
    private KnowledgeDocumentVO toVO(KnowledgeDocumentDO documentDO) {
        KnowledgeDocumentVO vo = new KnowledgeDocumentVO();
        vo.setId(documentDO.getId());
        vo.setKbId(documentDO.getKbId());
        vo.setDocName(documentDO.getDocName());
        vo.setSourceType(documentDO.getSourceType());
        vo.setSourceLocation(documentDO.getSourceLocation());
        vo.setScheduleEnabled(documentDO.getScheduleEnabled());
        vo.setScheduleCron(documentDO.getScheduleCron());
        vo.setEnabled(Integer.valueOf(1).equals(documentDO.getEnabled()));
        vo.setChunkCount(documentDO.getChunkCount());
        vo.setFileUrl(documentDO.getFileUrl());
        vo.setFileType(documentDO.getFileType());
        vo.setFileSize(documentDO.getFileSize());
        vo.setProcessMode(documentDO.getProcessMode());
        vo.setIngestionSpec(documentDO.getIngestionSpec());
        vo.setPipelineId(documentDO.getPipelineId());
        vo.setStatus(documentDO.getStatus());
        vo.setCreatedBy(documentDO.getCreatedBy());
        vo.setUpdatedBy(documentDO.getUpdatedBy());
        vo.setCreateTime(documentDO.getCreateTime());
        vo.setUpdateTime(documentDO.getUpdateTime());
        // chunksEdited 第一版不填充，随 t_knowledge_chunk 表就绪后补
        return vo;
    }

    @Override
    public List<KnowledgeDocumentSearchVO> search(String keyword, int limit) {
        if (!StringUtils.hasText(keyword)) {
            return Collections.emptyList();
        }

        // limit 夹取到 [1, 20]，防前端传负值或超大值
        int size = Math.min(Math.max(limit, 1), 20);
        Page<KnowledgeDocumentDO> page = new Page<>(1, size);
        // deleted 条件由 MyBatis-Plus 逻辑删除自动追加，无需手写
        LambdaQueryWrapper<KnowledgeDocumentDO> queryWrapper = Wrappers.lambdaQuery(KnowledgeDocumentDO.class)
                .like(KnowledgeDocumentDO::getDocName, keyword)
                .orderByDesc(KnowledgeDocumentDO::getUpdateTime);
        List<KnowledgeDocumentDO> records = documentMapper.selectPage(page, queryWrapper).getRecords();

        List<KnowledgeDocumentSearchVO> result = records.stream()
                .map(this::toSearchVO)
                .collect(Collectors.toList());
        if (result.isEmpty()) {
            return result;
        }

        // 回填知识库名：先收集去重 kbId，再批量查一次，避免 N+1
        Set<String> kbIds = result.stream()
                .map(KnowledgeDocumentSearchVO::getKbId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (kbIds.isEmpty()) {
            return result;
        }
        List<KnowledgeBaseDO> bases = knowledgeBaseMapper.selectByIds(kbIds);
        if (bases == null || bases.isEmpty()) {
            return result;
        }
        Map<String, String> nameMap = bases.stream()
                .collect(Collectors.toMap(KnowledgeBaseDO::getId, KnowledgeBaseDO::getName, (a, b) -> a));
        result.forEach(item -> item.setKbName(nameMap.get(item.getKbId())));
        return result;
    }

    @Override
    public IPage<KnowledgeDocumentChunkLogVO> getChunkLogs(String docId, Page<KnowledgeDocumentChunkLogVO> page) {
        Page<KnowledgeDocumentChunkLogDO> mpPage = new Page<>(page.getCurrent(), page.getSize());
        LambdaQueryWrapper<KnowledgeDocumentChunkLogDO> queryWrapper = Wrappers.lambdaQuery(KnowledgeDocumentChunkLogDO.class)
                .eq(KnowledgeDocumentChunkLogDO::getDocId, docId)
                .orderByDesc(KnowledgeDocumentChunkLogDO::getCreateTime);
        IPage<KnowledgeDocumentChunkLogDO> result = chunkLogMapper.selectPage(mpPage, queryWrapper);

        Page<KnowledgeDocumentChunkLogVO> voPage = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        voPage.setRecords(result.getRecords().stream()
                .map(this::toChunkLogVO)
                .collect(Collectors.toList()));
        return voPage;
    }

    private KnowledgeDocumentSearchVO toSearchVO(KnowledgeDocumentDO documentDO) {
        KnowledgeDocumentSearchVO vo = new KnowledgeDocumentSearchVO();
        vo.setId(documentDO.getId());
        vo.setKbId(documentDO.getKbId());
        vo.setDocName(documentDO.getDocName());
        return vo;
    }

    private KnowledgeDocumentChunkLogVO toChunkLogVO(KnowledgeDocumentChunkLogDO logDO) {
        KnowledgeDocumentChunkLogVO vo = new KnowledgeDocumentChunkLogVO();
        vo.setId(logDO.getId());
        vo.setDocId(logDO.getDocId());
        vo.setStatus(logDO.getStatus());
        vo.setProcessMode(logDO.getProcessMode());
        vo.setParseProfile(logDO.getParseProfile());
        vo.setPipelineId(logDO.getPipelineId());
        // pipelineName 需 IngestionPipeline 模块解析，后置（见诚实标注）
        vo.setExtractDuration(logDO.getExtractDuration());
        vo.setChunkDuration(logDO.getChunkDuration());
        vo.setEmbedDuration(logDO.getEmbedDuration());
        vo.setPersistDuration(logDO.getPersistDuration());
        vo.setTotalDuration(logDO.getTotalDuration());
        vo.setChunkCount(logDO.getChunkCount());
        vo.setErrorMessage(logDO.getErrorMessage());
        vo.setStartTime(logDO.getStartTime());
        vo.setEndTime(logDO.getEndTime());
        vo.setCreateTime(logDO.getCreateTime());
        Long totalDuration = logDO.getTotalDuration();
        if (totalDuration != null) {
            vo.setOtherDuration(Math.max(0, getOther(logDO, totalDuration)));
        }
        return vo;
    }

    /**
     * 计算"其他耗时"：总耗时减去已记录的分阶段耗时
     * <p>pipeline 模式只记分块 + 持久化；chunk 模式记提取 + 分块 + 嵌入 + 持久化
     */
    private static long getOther(KnowledgeDocumentChunkLogDO logDO, Long totalDuration) {
        boolean pipelineMode = ProcessMode.PIPELINE.getValue().equalsIgnoreCase(logDO.getProcessMode());
        long extract = logDO.getExtractDuration() == null ? 0 : logDO.getExtractDuration();
        long chunk = logDO.getChunkDuration() == null ? 0 : logDO.getChunkDuration();
        long embed = logDO.getEmbedDuration() == null ? 0 : logDO.getEmbedDuration();
        long persist = logDO.getPersistDuration() == null ? 0 : logDO.getPersistDuration();
        return pipelineMode
                ? totalDuration - chunk - persist
                : totalDuration - extract - chunk - embed - persist;
    }
}
```

> **编译前自查**：`Wrappers.lambdaQuery(KnowledgeDocumentChunkLogDO.class)` 已在原文件 import `Wrappers`（是）；`$` `IngestionSpec` 来自 `knowledge.ingestion`；`LambdaUpdateWrapper` 原文件已 import。

### 4.10 `knowledge/controller/KnowledgeDocumentController.java`（编辑：新增 1 端点）

在 `upload(...)` 端点之后、`delete(...)` 端点之前插入：

```java
    /**
     * 开始分块：抽取文本 → 分块 → 嵌入并写入向量库
     * <p>发 MQ 后立即返回，状态由消费侧异步推进
     */
    @PostMapping("/knowledge-base/docs/{doc-id}/chunk")
    public Result<Void> startChunk(@PathVariable(value = "doc-id") String docId) {
        documentService.startChunk(docId);
        return Results.success(null);
    }
```

（`PostMapping`、`PathVariable`、`Result`、`Results` 均已在该文件 import；无需新增 import。）

---

## §5 配置与依赖

- **无需新增配置项**：`knowledge-document-chunk_topic${unique-name:}` 与 `..._cg${unique-name:}` 沿用既有 `${unique-name:}` 占位约定（与 `knowledge-base-cleanup_topic` 同款），本地默认值为空串，同环境多实例共享同一 topic/group。
- **RocketMQ**：需本地已启动（testrag 已接入 `rocketmq-spring-boot-starter`，`DelegatingTransactionListener` 已注册）。
- **依赖均已就绪**：hutool-all（`SecureUtil`/`JSONUtil`）、Tika、pgvector、嵌入 API（SiliconFlow `Qwen3-Embedding-8B`, dim=1536）、`RagDefaultProperties.dimension`。
- **无需建表**：`t_knowledge_chunk`、`t_knowledge_document_chunk_log` 已在页面3 / 前期交付。

---

## §6 验收步骤

1. **编译**：`cd E:\IdeaProjects\testrag\backend; .\mvnw.cmd -DskipTests compile` → BUILD SUCCESS。
2. **启动自检**：应用能起来，`ParserRegistry.selfCheck` 通过；`KnowledgeDocumentChunkTransactionChecker` 的 `@PostConstruct` 完成 topic 注册（日志可见）。
3. **端到端（Chunk 模式）**：
   1. 选一个已配置 `embeddingModel` 的知识库，上传一个含文本的文件（如 `.md`/`.txt`/`.pdf`）→ 返回 `pending`。
   2. `POST /knowledge-base/docs/{docId}/chunk` → 立即返回成功（不等解析）。
   3. 轮询 `GET /knowledge-base/docs/{docId}`：`status` 由 `pending` → `running` → `success`，`chunkCount > 0`。
   4. `GET /knowledge-base/docs/{docId}/chunk-logs`：最新一条 `success`，四段耗时 + `totalDuration` 均有值。
   5. 查 `t_knowledge_chunk`：该 docId 下存在若干行，`content`、`embedding_text`、`token_count` 均非空；向量库（pgvector）对应分区存在该 docId 的向量。
4. **重复触发防护**：对 `running` 中的文档再次 `POST .../chunk` → 接口报错「文档分块操作正在进行中，请稍后再试」，且不产生第二条可消费消息。
5. **失败路径**：上传一个「能过上传类型白名单、但分块阶段会失败」的样本（或临时把 `rag.default.dimension` 配错以触发维度校验）→ 文档 `status=failed`，`chunk-logs` 记 `failed` + `errorMessage`。
6. **上传前置拦截**：上传一个无解析器的类型（如 `.zip`）→ 返回「暂不支持的文件类型」，且对象存储中不留孤儿文件。
7. **删除级联**：删除某文档后，`t_knowledge_chunk` 中该 docId 的记录被逻辑删除、向量库中该 docId 向量被清除，`t_knowledge_document_chunk_log` 中该 docId 记录被物理删除。

---

## §7 完成边界与后续

**本阶段完成即**：
- `IngestionKernel`/`DefaultIngestionKernel`/`IngestionOutcome` 五步骨架唯一化；
- `RelationalChunkSink` 与既有 `VectorChunkSink` 共同构成 `ChunkIndexWriter` 的两个落点；
- 功能13「开始分块」异步链路（HTTP → 事务消息 → 消费者 → 内核 → 状态机 + 分块日志）打通。

**本阶段明确不含（留待后续）**：
- **6.6 调度**：`KnowledgeDocumentScheduleService.upsertSchedule/deleteByDocId`、`CronScheduleHelper` 校验——`startChunk`/`upload`/`delete` 内的相关 `TODO [阶段6.6]` 届时替换为真实调用。
- **Pipeline 数据通道**：`IngestionPipelineService`/`IngestionEngine`/`runPipelineProcess`——入口与 `runChunkTask` 的 `PIPELINE` 分支届时改为真实管道执行。
- **功能12 文档启用/禁用**：`enable(docId, enabled)`（依赖页面3 已交付的 `knowledgeChunkService.embedPersistedChunks` 与 `vectorStoreService`）——独立功能，另行安排。
- **`toVO.chunksEdited` 回填**：`findEditedDocIds`（需 `chunkMapper`）——页面3 表已就绪，可另行补齐。
