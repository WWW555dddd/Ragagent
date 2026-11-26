# Tasks

- [x] Task 1（Batch A）：内核骨架与关系库落点
  - [x] SubTask 1.1：新建 `core/ingest/IngestionKernel.java`（五步骨架接口）
  - [x] SubTask 1.2：新建 `core/ingest/IngestionOutcome.java`（record + IngestionTimings）
  - [x] SubTask 1.3：新建 `core/ingest/DefaultIngestionKernel.java`（默认实现，含 parserOptions）
  - [x] SubTask 1.4：新建 `knowledge/sink/RelationalChunkSink.java`（`@Order(HIGHEST_PRECEDENCE)`）
  - [x] SubTask 1.5：编译 `.\mvnw.cmd -DskipTests compile` 通过

- [x] Task 2（Batch B）：RocketMQ 事务消息三件套
  - [x] SubTask 2.1：新建 `knowledge/mq/event/KnowledgeDocumentChunkEvent.java`
  - [x] SubTask 2.2：新建 `knowledge/mq/KnowledgeDocumentChunkConsumer.java`（回填 UserContext）
  - [x] SubTask 2.3：新建 `knowledge/mq/KnowledgeDocumentChunkTransactionChecker.java`（`@PostConstruct` 注册 topic 回查）
  - [x] SubTask 2.4：编译通过

- [x] Task 3（Batch C）：服务编排与端点接线
  - [x] SubTask 3.1：`KnowledgeDocumentService` 新增 `startChunk` / `executeChunk` 声明
  - [x] SubTask 3.2：`KnowledgeDocumentServiceImpl` 新增 6 个依赖字段 + `chunkTopic`，实现 `startChunk`（条件 UPDATE 置 RUNNING + 发事务消息）
  - [x] SubTask 3.3：`KnowledgeDocumentServiceImpl` 实现 `executeChunk` / `runChunkTask` 与私有辅助（documentRef / markChunkSucceeded / markChunkFailed / refreshMimeType / readFileBytes / updateChunkLog）
  - [x] SubTask 3.4：upload 补 `parserRegistry.canParse` 前置拦截 + 拒绝时回收对象
  - [x] SubTask 3.5：delete 补分块日志物理删除 + `chunkIndexWriter.deleteDocument` 级联
  - [x] SubTask 3.6：`KnowledgeDocumentController` 新增 `POST /knowledge-base/docs/{doc-id}/chunk`
  - [x] SubTask 3.7：编译通过

- [x] Task 4：编译与产物验证
  - [x] SubTask 4.1：`.\mvnw.cmd -DskipTests compile` → BUILD SUCCESS
  - [x] SubTask 4.2：核对 7 个新文件存在、3 个编辑文件到位

# Task Dependencies
- Task 2 依赖 Task 1（消费者依赖于 `executeChunk`，内核需先就绪）
- Task 3 依赖 Task 1 与 Task 2（编排需引用内核与事件类型）
- Task 4 依赖 Task 1 / 2 / 3
