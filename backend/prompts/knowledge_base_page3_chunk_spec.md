# Spec：页面3 Chunk 管理（功能 18–23）复刻

- 目标工程：`E:\IdeaProjects\testrag\backend`（单 module，包根 `org.example.testrag`）
- 蓝本：`E:\IdeaProjects\ragent`（多 module，包根 `com.nageoffer.ai.ragent`）
- 本 Spec 只**设计**，落地物是 `knowledge_base_page3_chunk_prompt.md`（自包含执行提示词）；不在 testrag 直接改源码。

## 1. 范围

页面3 = 一个文档下的分块（Chunk）管理页，对应 ragent `KnowledgeChunkController` 的 6 个 REST 端点：

| 功能 | 端点 | 说明 |
|---|---|---|
| 18 | `GET /knowledge-base/docs/{doc-id}/chunks` | 分页查询，支持 `enabled` 过滤，按 `chunk_index` 升序 |
| 19 | `POST /knowledge-base/docs/{doc-id}/chunks` | 新增（文档必须 enabled=1 且非 RUNNING），落库 + 同步写向量 |
| 20 | `PUT /knowledge-base/docs/{doc-id}/chunks/{chunk-id}` | 编辑正文（内容变更才写；同步改 `embedding_text` + 向量） |
| 21 | `DELETE /knowledge-base/docs/{doc-id}/chunks/{chunk-id}` | 逻辑删除 + `chunk_count-1` + 删向量 |
| 22 | `PATCH /knowledge-base/docs/{doc-id}/chunks/{chunk-id}/enable?value=` | 单条启停；启用前置校验“文档已启用” |
| 23 | `PATCH /knowledge-base/docs/{doc-id}/chunks/batch-enable?value=` | 批量启停，body `chunkIds`，上限 500，空列表拒绝 |

不含：`ChunkMetadataResolver`（检索侧上下文组装）、`RelationalChunkSink`（6.4 摄取写入侧）、前端（testrag 无前端工程）。

## 2. 决策点（decision-complete）

- **D1 建表归属**：`t_knowledge_chunk` + `KnowledgeChunkDO` + `KnowledgeChunkMapper` 由**本阶段**创建（页面3 CRUD 直接依赖）。写向量的 `RelationalChunkSink` 属 6.4，本阶段不做，届时复用本阶段的 DO/Mapper。
- **D2 补 `VectorTargetResolver`**：testrag 尚无。对应 ragent `knowledge/support/VectorTargetResolver`，用 testrag 的 `RagDefaultProperties`（字段 `dimension`）替代 ragent `RAGDefaultProperties`；缺配置直接抛异常不回落。
- **D3 补 `TokenCounterService`**：testrag 尚无。对应 ragent `infra-ai/token`（`TokenCounterService` + `HeuristicTokenCounterService`），落在 testrag `rag/infra/token`（与现有 `rag/infra/{embedding,vlm}` 同构）。
- **D4 永久忽略 `@LogRecord` / `bizChangeLogContext` / audit 包**：不写注解、不写快照；但保留其携带的**控制流**（`skip()`→等价 `return;`）与守卫/事务语义。
- **D5 事务**：`create/update/delete/enableChunk/updateEnabledByDocId/deleteByDocId` 标 `@Transactional(rollbackFor=Exception.class)`；`batchToggleEnabled` 不标方法级事务，改用注入的 `TransactionOperations` 手动包裹（与蓝本一致）；`embedPersistedChunks` 只读无事务。
- **D6 关系表只做软删**：`@TableLogic deleted`；向量侧不走本方法的逻辑删除自动过滤，删除向量按 chunkId 显式调用 `VectorStoreService`。
- **D7 契约复用**：返回 `Result/Results`（用 testrag `Results.success()` 无参重载）；异常用 `common.convention.exception.Client/ServiceException`；`SecureUtil.sha256`（hutool）；`BeanUtil.toBean` DO→VO（hutool 自动 Date→LocalDateTime）。

## 3. 文件清单

新增（testrag，均新建）：

| # | 文件 | 来源 |
|---|---|---|
| 1 | `resources/db/t_knowledge_chunk.sql` | 新写 DDL |
| 2 | `knowledge/dao/entity/KnowledgeChunkDO.java` | 蓝本 DO |
| 3 | `knowledge/dao/mapper/KnowledgeChunkMapper.java` | 蓝本 Mapper |
| 4 | `knowledge/controller/vo/KnowledgeChunkVO.java` | 蓝本 VO |
| 5 | `knowledge/controller/request/KnowledgeChunkCreateRequest.java` | 蓝本 Request |
| 6 | `knowledge/controller/request/KnowledgeChunkUpdateRequest.java` | 蓝本 Request |
| 7 | `knowledge/controller/request/KnowledgeChunkPageRequest.java` | 蓝本 Request |
| 8 | `knowledge/controller/request/KnowledgeChunkBatchRequest.java` | 蓝本 Request |
| 9 | `knowledge/controller/KnowledgeChunkController.java` | 蓝本 Controller |
| 10 | `knowledge/service/KnowledgeChunkService.java` | 蓝本接口 |
| 11 | `knowledge/service/impl/KnowledgeChunkServiceImpl.java` | 蓝本 Impl（去审计） |
| 12 | `knowledge/support/VectorTargetResolver.java` | 蓝本 support，改配置类 |
| 13 | `rag/infra/token/TokenCounterService.java` | 蓝本 infra-ai/token 接口 |
| 14 | `rag/infra/token/HeuristicTokenCounterService.java` | 蓝本 impl |

外部依赖（已存在，仅引用不改）：`ChunkAssembler.restore`、`Chunk`、`EmbeddedChunk`、`core.ingest.embed.ChunkEmbeddingService`、`core.ingest.VectorTarget`、`rag.core.vector.VectorStoreService`、`RagDefaultProperties`、`KnowledgeBaseDO`、`KnowledgeDocumentDO`、`common.context.UserContext`、`common.convention.exception.{Client,Service}Exception`。

## 4. 批分批

- 批次 A（地基）：文件 1–3 + 12–14（表/DO/Mapper/两个补件）→ 可编译。
- 批次 B（契约）：文件 4–8（VO + 4 Request）。
- 批次 C（服务）：文件 10–11（接口 + 实现）。
- 批次 D（入口）：文件 9（Controller）。

## 5. 验证

1. `cd E:\IdeaProjects\testrag\backend && .\mvnw.cmd -DskipTests compile` 全绿。
2. 执行 `resources/db/t_knowledge_chunk.sql` 建表（PG `127.0.0.1:5433/testrag`）。
3. 需存在一个 `enabled=1` 且 `status != running` 的文档，其知识库已配 `embedding_model` + `collection_name`，且 pgvector 表 `t_knowledge_vector` 已建。
4. 逐个打 6 个端点（curl）：先 POST 造 chunk → GET 列表可见 → PUT 改字 → PATCH 单条 disable/再 enable → PATCH batch-enable → DELETE。
5. 断言：新增/启用后向量库有该 chunkId 记录；禁用/删除后向量库无该 chunkId。

## 6. 完成边界

- 本阶段只交付页面3 的 6 个端点与两条补件；**不接线**功能12（文档启停）与功能13（开始分块）、不写 `RelationalChunkSink`。
- `KnowledgeChunkService` 需实现全部 8 个接口方法（含 `updateEnabledByDocId`/`embedPersistedChunks`/`deleteByDocId`），即使其调用方在后续阶段接入——保证接口完整可编译。
- 文档删除级联 chunk 的接线属后续阶段，本阶段仅提供 `deleteByDocId`。

## 7. 待批准

请确认本 Spec 的 D1–D7 决策与文件清单；批准后据此生成 `knowledge_base_page3_chunk_prompt.md` 并交付。
