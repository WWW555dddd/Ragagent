# 阶段 6.4 摄取内核（Ingestion Kernel）Spec

## Why
testrag 知识库链路已完成解析器（6.1）、分块（6.2）、嵌入与向量存储（6.3）以及页面3 Chunk 管理，但缺少一条把「字节 → 解析 → 分块 → 向量化 → 落库」串起来的唯一执行骨架，也缺少文档「开始分块」（功能13）的异步触发链路，导致已落地的三层能力无法被端到端调用。

## What Changes
- 新增摄取内核：`IngestionKernel` / `IngestionOutcome` / `DefaultIngestionKernel`，固化 identity → parse → chunk → embed → index 五步骨架，调用方不可跳过、换序、替换。
- 新增关系库落点 `RelationalChunkSink`（`ChunkSink` 实现，`@Order(HIGHEST_PRECEDENCE)`），与既有 `VectorChunkSink` 共同构成 `ChunkIndexWriter` 的两个落点。
- 新增 RocketMQ 事务消息三件套：`KnowledgeDocumentChunkEvent` / `KnowledgeDocumentChunkConsumer` / `KnowledgeDocumentChunkTransactionChecker`。
- `KnowledgeDocumentService` 新增 `startChunk(String)` / `executeChunk(String)`；`KnowledgeDocumentServiceImpl` 补齐依赖字段、实现两方法与 `runChunkTask` 及私有辅助。
- 收尾同一链路上的两个既有 TODO：upload 的 `parserRegistry.canParse` 前置拦截、delete 的 `chunkLogMapper` 物理删除 + `chunkIndexWriter.deleteDocument` 级联。
- 新增端点 `POST /knowledge-base/docs/{doc-id}/chunk`。
- 不含 **BREAKING** 变更：既有方法语义与页面3 单块增删行为保持不变。

## Impact
- Affected specs: 知识库文档管理（功能13 开始分块）、文档摄取链路（内核骨架）
- Affected code: `core/ingest/`、`knowledge/sink/`、`knowledge/mq/`、`knowledge/service(impl)/`、`knowledge/controller/`
- 明确不含：6.6 调度（`scheduleService` / `CronScheduleHelper` 以 `TODO [阶段6.6]` 桩替）、Pipeline 数据通道（入口拒绝 + 内核分支显式失败）、功能12 文档启用/禁用、`toVO.chunksEdited` 回填

## ADDED Requirements

### Requirement: 五步摄取内核
系统 SHALL 提供唯一一条摄取执行序列，固定为 identity（MIME 识别）→ parse（MIME × 档位 → Block）→ chunk（Block → Chunk）→ embed（向量化并按落点维度校验）→ index（ChunkSink 扇出）。

#### Scenario: Chunk 模式正常摄取
- **WHEN** 调用方传入非空字节、文档身份、文档级配置与向量落点
- **THEN** 内核依次完成五步，返回含 MIME、命中解析器、Block 数、块列表与四段耗时的 `IngestionOutcome`，失败任一步则抛 `ClientException`

#### Scenario: 空字节或不可识别类型
- **WHEN** 字节为空或 `MimeTypeDetector` 无法识别类型
- **THEN** 内核抛 `ClientException`，不进入后续步骤

### Requirement: 关系库落点
系统 SHALL 提供 `RelationalChunkSink`，在 `t_knowledge_chunk` 写入块（展示文本、向量文本、token 数、哈希），并支持按 docId 清理。

#### Scenario: 落库与替换
- **WHEN** `ChunkIndexWriter` 扇出到该落点时
- **THEN** 先按 docId 删除历史块，再逐块写入 `content` / `embedding_text` / `token_count` 等字段

### Requirement: 文档开始分块异步链路
系统 SHALL 通过 `POST /knowledge-base/docs/{doc-id}/chunk` 触发分块：校验文档存在后发送 RocketMQ 事务消息，本地事务以条件 UPDATE 置 `RUNNING`（仅当当前状态非 RUNNING），half 消息由 `KnowledgeDocumentChunkTransactionChecker` 按 topic 回查，消费者调用 `executeChunk` 执行五步摄取并维护状态机与分块日志。

#### Scenario: 首次触发
- **WHEN** 对 `pending` 文档调用该端点
- **THEN** 接口立即返回成功，文档状态由 `pending` → `running` → `success`（成功）或 `failed`（失败），`chunkCount` 与分块日志相应回填

#### Scenario: 并发重复触发
- **WHEN** 对 `running` 中的文档再次调用该端点
- **THEN** 条件 UPDATE 影响行数为 0，抛「文档分块操作正在进行中，请稍后再试」，不产生第二条可消费消息

#### Scenario: Pipeline 模式
- **WHEN** 文档 `processMode` 为 `PIPELINE`
- **THEN** `runChunkTask` 显式抛错并记一条 `failed` 日志，不静默降级为默认分块

### Requirement: 上传前置类型拦截
上传 SHALL 使用与分块阶段同一套 MIME 路由校验（`parserRegistry.canParse`），无解析器的类型直接拒绝并回收已落盘对象，避免存储中留下孤儿文件。

#### Scenario: 上传无解析器类型
- **WHEN** 上传 `.zip` 等无解析器类型
- **THEN** 返回「暂不支持的文件类型」，且对象存储中不留孤儿文件

### Requirement: 删除级联
删除文档 SHALL 在同一链路中清理分块日志（物理删除）与全部落点（关系库块 + 向量）。

#### Scenario: 删除已分块文档
- **WHEN** 删除文档（非 RUNNING）
- **THEN** `t_knowledge_document_chunk_log` 该 docId 记录被物理删除，`t_knowledge_chunk` 该 docId 块被删除，向量库该 docId 向量被清除，文档本体逻辑删除
