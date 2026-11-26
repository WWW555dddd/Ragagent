# 任务背景

我在 testrag 项目（`E:\IdeaProjects\testrag\backend`）里**一比一复刻** ragent 项目（`E:\IdeaProjects\ragent`，参考蓝本）的知识库管理模块。当前聚焦**页面2：文档管理（KnowledgeDocumentsPage，路由 `/knowledge-base/{kb-id}/docs`）**。testrag 是单 module Spring Boot 项目，包名根 `org.example.testrag`；ragent 是多 module，包名根 `com.nageoffer.ai.ragent`。

# 约定（硬约束，必须遵守）

1. **不要简化**：完整复刻 ragent 业务逻辑（守卫/事务/状态机/校验/哨兵翻译等），核心链路 100% 保留。依赖未就绪的模块才允许桩替或 TODO 后置，且必须诚实标注。
2. **永久忽略 `@LogRecord` 与 `bizChangeLogContext`**：testrag 不引入 mzt-biz-log 变更审计框架，所有 before/after 快照、@LogRecord 注解一律不写（非 TODO，是永久决定）。
3. **给提示词而非直接创建文件**：我要的是可复制的代码提示词文本，不要直接用 Write/Edit 改我的文件。
4. **包名映射**：ragent `com.nageoffer.ai.ragent.*` → testrag `org.example.testrag.*`；`framework.exception.ClientException` → `common.convention.exception.ClientException`；返回结构 `Results/Result`；`UserContext`（testrag 已有，`@UtilityClass`，`UserContext.getUsername()` 取当前用户）。
5. **testrag 现状**：PG（`127.0.0.1:5433/testrag`，密码 `Whz258369`）+ Redis（6379/`123456`）+ Sa-Token + MyBatis-Plus（分页/逻辑删除 `deleted`/自动填充）已就绪。application.yml 已配 RocketMQ/RustFS/Redisson/嵌入 API（SiliconFlow `Qwen/Qwen3-Embedding-8B`，dimension=1536）/pgvector。

# 基础设施选型（已定）

- 向量库走 **pg**（复用 testrag 库 + pgvector 扩展）
- 嵌入走 **云端 API**（SiliconFlow，非本地 Ollama）
- 对象存储用 **RustFS**（S3 兼容，端口 9000，账密 `rustfsadmin/rustfsadmin`），非 MinIO

# 已完成进度（页面1 + 页面2 部分）

## 页面1 知识库（前置依赖，已就绪）
- `KnowledgeBaseController/Service/Impl` + `KnowledgeBaseDO/Mapper` + 5 个 CRUD
- 删除清理链路：`KnowledgeBaseCleanupConsumer` + `KnowledgeBaseCleanupTransactionChecker`（事务消息）
- `FileStorageService`（interface，桩实现 `LoggingFileStorageService`，当前有 createKnowledgeSpace/deleteKnowledgeSpace/deleteByUrl/upload 桩）
- `VectorStoreAdmin`（桩，ensure/drop/exists space）
- MQ 框架：`MessageQueueProducer`/`RocketMQProducerAdapter`/`DelegatingTransactionListener`/`TransactionChecker`
- `JsonbTypeHandler`（ingestionSpec JSONB 列处理）

## 页面2 文档管理已落地功能
| 功能 | 端点 | 状态 |
|---|---|---|
| 6 摄取配置 schema | GET `/knowledge-base/docs/ingestion-spec-schema` | ✅ `IngestionSpecSchemaProvider`（profileExtensions 硬编码 `csv/xls/xlsx`，TODO 等 ParserRegistry 6.1） |
| 7 文档列表分页 | GET `/knowledge-base/{kb-id}/docs` | ✅ |
| 9 文档详情 | GET `/knowledge-base/docs/{docId}` | ✅ |
| 10 文档更新 | PUT `/knowledge-base/docs/{docId}` | ✅ CHUNK 分支完整，PIPELINE 桩抛异常 |
| 11 文档删除 | DELETE `/knowledge-base/docs/{docId}` | ✅ 同步级联（非事务消息），文件清理调 fileStorageService.deleteByUrl，3 项级联 TODO |
| 8 文档上传 | POST `/knowledge-base/{kb-id}/docs/upload` | ✅ upload 方法逻辑完整，`FileStorageService.upload` 桩（`stub://` 占位，不真实落盘） |

## 已落地的核心组件
- `IngestionSpecCodec` + `IngestionSpec` + `ChunkBudget` + `ParseProfile`（均在 `knowledge/ingestion` 包）：哨兵 `-1`↔`Integer.MAX_VALUE` 翻译、构造期校验、normalize/read/write 三方法、SpecWire 线路 record
- 三个枚举（`knowledge/enums`）：`DocumentStatus`(PENDING/RUNNING/FAILED/SUCCESS) + `ProcessMode`(CHUNK/PIPELINE) + `SourceType`(FILE/URL)
- `StoredFileDTO`（`rag/dto`）
- `RagSemaphoreProperties` + `SemaphoreInitializer`（`knowledge/config`，Redisson 上传信号量，复用 Redis）
- `KnowledgeDocumentDO`（字段齐全含 ingestionSpec/status/mimeType/processMode 等）+ `KnowledgeDocumentMapper`
- `t_knowledge_document` 表已建

# 页面2 剩余功能（按优先级）

| 功能 | 端点 | 依赖 | 备注 |
|---|---|---|---|
| 8 真实落盘 | （upload 桩升级） | objectStorageClient(S3 SDK) + Tika + DisplayType | **紧接的下一步**，引 AWS S3 SDK + Tika，实现 DefaultFileStorageService |
| 16 预览 | GET `/knowledge-base/docs/{docId}/preview` | commonmark + fileStorage.openStream | 判 markdown→流式读文本 |
| 17 源文件 | GET `/knowledge-base/docs/{docId}/file` | fileStorage.openStream | 流式下载 |
| 14 搜索 | GET `/knowledge-base/docs/search` | documentMapper | 关键字搜文档 |
| 15 分块日志 | GET `/knowledge-base/docs/{docId}/chunk-logs` | t_knowledge_document_chunk_log 表+mapper（未建） | 需先建表 |
| 12 启用/禁用 | PATCH `/knowledge-base/docs/{docId}/enable` | chunk 模块(页面3)+向量写入层(6.3)+调度(6.6) | **后置**到 6.3 就绪（enable 是重嵌入链路，非单字段 update） |
| 13 分块 | POST `/knowledge-base/docs/{doc-id}/chunk` | 抽取/分块/嵌入/MQ/调度 | **阶段6 压轴**，最复杂 |

# 关键技术点回顾（写新提示词时遵守的模式）

1. **选择性更新**：`LambdaUpdateWrapper` + 字段非空判断 `.set()`，禁止 `updateById(整个DO)`（避免 null 覆盖）
2. **状态守卫**：`DocumentStatus.RUNNING` 命中即抛"分块中无法修改/删除"，防止与异步分块竞态
3. **ingestionSpec 落库**：`ingestionSpecCodec.normalize()` 归一化 + `setSql("ingestion_spec = CAST({0} AS jsonb)", spec)`（`{0}` 参数占位防注入，CAST 转 jsonb）
4. **校验前置**：纯校验排在第一个副作用（落对象存储）前，避免孤儿文件
5. **best-effort 清理**：文件清理 try-catch 吞异常只 warn，不阻塞主事务
6. **逻辑删除**：`setDeleted(1)` + `deleteById(DO)`，@TableLogic 转 UPDATE
7. **字段 key 同源**：schema 下发的 key/codec 读取的 key/前端提交的 key 三处共用 `IngestionSpecCodec.KEY_*` 常量
8. **事务消息仅知识库 delete 用**：文档 delete 是同步级联（轻量），别混用

# 参考文件位置（ragent 蓝本，需要时读）

- 文档 Service：`bootstrap/src/main/java/com/nageoffer/ai/ragent/knowledge/service/impl/KnowledgeDocumentServiceImpl.java`
- 文档 Controller：`bootstrap/.../knowledge/controller/KnowledgeDocumentController.java`
- 对象存储实现：`bootstrap/.../rag/service/impl/DefaultFileStorageService.java`（含 upload/Tika 类型检测/DisplayType）
- StoredFileDTO：`bootstrap/.../rag/dto/StoredFileDTO.java`
- DisplayType：`bootstrap/.../rag/util/DisplayType.java`（文件类型枚举）
- IngestionSpecCodec：`bootstrap/.../knowledge/support/IngestionSpecCodec.java`
- SemaphoreInitializer：`bootstrap/.../knowledge/config/SemaphoreInitializer.java`
- 建表脚本：`resources/database/schema_pg.sql` + `resources/database/upgrades/v1.1.0/`

# 下一步

请基于以上记忆，继续为我写**对象存储真实接入（AWS S3 SDK + Tika + DisplayType + DefaultFileStorageService）的复刻提示词**，让 upload 桩升级为真实落盘 RustFS。提示词要求：① 不简化 ② 给提示词文本不直接改文件 ③ 标注 testrag 包名映射 ④ 依赖未就绪处诚实标注。