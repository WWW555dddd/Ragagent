# Phase 4b 执行提示词 — Part 3/3

> 接上 Part 1/3（批次 1-6）和 Part 2/3（批次 7-12）。本文件包含 DDL、配置说明、验收步骤与完成边界。

---

## §5 配置与依赖

### DDL（在 testrag PG 5433/testrag 执行）

```sql
-- ============================================
-- 数据摄取管道表
-- ============================================
CREATE TABLE IF NOT EXISTS t_ingestion_pipeline (
    id            VARCHAR(20)   NOT NULL PRIMARY KEY,
    name          VARCHAR(100)  NOT NULL,
    description   TEXT,
    created_by    VARCHAR(20)   NOT NULL DEFAULT '',
    updated_by    VARCHAR(20)   NOT NULL DEFAULT '',
    create_time   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       SMALLINT      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ingestion_pipeline_name
    ON t_ingestion_pipeline (name) WHERE deleted = 0;
COMMENT ON TABLE t_ingestion_pipeline IS '数据摄取管道表';

-- ============================================
-- 管道节点表
-- ============================================
CREATE TABLE IF NOT EXISTS t_ingestion_pipeline_node (
    id              VARCHAR(20)   NOT NULL PRIMARY KEY,
    pipeline_id     VARCHAR(20)   NOT NULL,
    node_id         VARCHAR(20)   NOT NULL,
    node_type       VARCHAR(16)   NOT NULL,
    next_node_id    VARCHAR(20),
    settings_json   JSONB,
    condition_json  JSONB,
    created_by      VARCHAR(20)   NOT NULL DEFAULT '',
    updated_by      VARCHAR(20)   NOT NULL DEFAULT '',
    create_time     TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         SMALLINT      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ingestion_pipeline_node_pipeline_node
    ON t_ingestion_pipeline_node (pipeline_id, node_id) WHERE deleted = 0;
CREATE INDEX IF NOT EXISTS idx_ingestion_pipeline_node_pipeline
    ON t_ingestion_pipeline_node (pipeline_id);
COMMENT ON TABLE t_ingestion_pipeline_node IS '管道节点表';

-- ============================================
-- 摄取任务表
-- ============================================
CREATE TABLE IF NOT EXISTS t_ingestion_task (
    id                VARCHAR(20)   NOT NULL PRIMARY KEY,
    pipeline_id       VARCHAR(20)   NOT NULL,
    source_type       VARCHAR(20)   NOT NULL,
    source_location   TEXT,
    source_file_name  VARCHAR(255),
    status            VARCHAR(16)   NOT NULL,
    chunk_count       INTEGER       NOT NULL DEFAULT 0,
    error_message     TEXT,
    logs_json         JSONB,
    metadata_json     JSONB,
    started_at        TIMESTAMP,
    completed_at      TIMESTAMP,
    created_by        VARCHAR(20)   NOT NULL DEFAULT '',
    updated_by        VARCHAR(20)   NOT NULL DEFAULT '',
    create_time       TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time       TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted           SMALLINT      NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_ingestion_task_pipeline
    ON t_ingestion_task (pipeline_id);
CREATE INDEX IF NOT EXISTS idx_ingestion_task_status
    ON t_ingestion_task (status);
COMMENT ON TABLE t_ingestion_task IS '摄取任务表';

-- ============================================
-- 摄取任务节点运行记录表
-- ============================================
CREATE TABLE IF NOT EXISTS t_ingestion_task_node (
    id            VARCHAR(20)   NOT NULL PRIMARY KEY,
    task_id       VARCHAR(20)   NOT NULL,
    pipeline_id   VARCHAR(20)   NOT NULL,
    node_id       VARCHAR(20)   NOT NULL,
    node_type     VARCHAR(16)   NOT NULL,
    node_order    INTEGER       NOT NULL DEFAULT 0,
    status        VARCHAR(16)   NOT NULL,
    duration_ms   BIGINT        NOT NULL DEFAULT 0,
    message       TEXT,
    error_message TEXT,
    output_json   TEXT,
    create_time   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       SMALLINT      NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_ingestion_task_node_task
    ON t_ingestion_task_node (task_id);
CREATE INDEX IF NOT EXISTS idx_ingestion_task_node_pipeline
    ON t_ingestion_task_node (pipeline_id);
CREATE INDEX IF NOT EXISTS idx_ingestion_task_node_status
    ON t_ingestion_task_node (status);
COMMENT ON TABLE t_ingestion_task_node IS '摄取任务节点运行记录表';
```

### application.yml — 无需新增
testrag 现有配置已全部覆盖：
- `ai.providers.siliconflow.url` + `ai.providers.siliconflow.apiKey` + `ai.providers.siliconflow.endpoints.chat`（`SiliconFlowChatClient` 读取）
- `rag.defaults.collection-name`（`IndexerNode` 读取）
- `HttpClientConfig` 已注册 `syncHttpClient` bean
- `MybatisPlusConfig` 已注册 `PaginationInnerInterceptor` + `MetaObjectHandler`（`create_time`/`update_time` 自动填充，`deleted` 逻辑删除）

### pom.xml — 无需新增
testrag 已有依赖：Spring Boot 3 / MyBatis-Plus 3.5+ / hutool-all / okhttp3 / sa-token / pgvector / jackson / lombok。

---

## §6 验收步骤

> 按用户惯例跳过。若执行本地验证：

1. `mvn -q -DskipTests compile` 通过（**重点关注**：65 个文件包名替换是否彻底、`IngestionEngine` 构造器注入 `List<IngestionNode>` 是否能找到全部 6 个节点、`SiliconFlowChatClient` 是否有循环依赖、`FeishuFetcher` 中 `@Qualifier("syncHttpClient")` OkHttpClient 与 `HttpClientHelper` 双重注入是否正常）。
2. 启动应用，观察无 Bean 缺失；6 个 `IngestionNode` 实现应全部被 Spring 实例化并注入 `IngestionEngine`。
3. `curl POST /ingestion/pipelines` → 返回 id。
4. `curl GET /ingestion/pipelines` → 列表含刚创建项。
5. `curl POST /ingestion/tasks` → 返回 `IngestionResult`（fetcher→parser→chunker→indexer 链路）。
6. `curl GET /ingestion/tasks/{id}` → `chunkCount > 0`，`status` 终态。
7. `curl GET /ingestion/tasks/{id}/nodes` → 节点运行记录。

**常见编译坑（优先级从高到低）**：

1. **⚠️ 核心类型签名校验（必须先做）**：本阶段 node/chunker/enricher/indexer 大量调用 testrag 已有核心类型的 record 方法。执行前请打开这 4 个文件确认签名完全匹配：
   - `core/chunk/model/ChunkBudget.java`：是否有 `(int maxChars, int overlap, int rowsPerChunk)` 构造器？是否有 `defaults()` / `wholeDocument()` / `defaultOverlapFor(int)` 静态方法？蓝图 `ChunkBudget` 是 record，testrag 若也是 record 则自动生成构造器。
   - `core/chunk/model/EmbeddedChunk.java`：是否有 `chunk()` / `embedding()` / `dimension()` / `content()` / `index()` 组件访问器？蓝图是 record，testrag 应同。
   - `core/parser/model/Block.java`：是否有 `getClass().getSimpleName()`（`NodeOutputExtractor.countByType` 用到）？OK。
   - `ChunkMetadata.java`（若存在）：`enricher`/`indexer` 节点调用 `.withExtras(Map)` 和 `.extras()`，请确认方法名不是 `withExtra`/`extra`。
   - `Chunk.java`：确认有 `.withMetadata(ChunkMetadata)` 方法（蓝图是 `Chunk` record 的 canonical constructor 或 builder 方法）。

2. `IngestionPipelineServiceImpl` 有 `import cn.hutool.core.bean.BeanUtil`（蓝图同用 hutool BeanUtil，不是 Spring BeanUtils）。

3. `IndexerNode` 的 `RagDefaultProperties.getCollectionName()` 方法签名需与 testrag 已有类一致——若 testrag 类方法名不同（如 `collectionName()`），按需对齐。

4. `ConditionEvaluator` 中 `default -> Objects.equals(...)` 为 Java 21 switch 表达式语法（testrag Spring Boot 3 默认 Java 21，OK）。

5. `IngestionEngine` 构造器注入 `List<IngestionNode>`——Spring 会自动收集全部 6 个 `@Component` 实现，确认无 `@Primary` 冲突。

6. `SiliconFlowChatClient` 和 `EmbeddingService` 共用 `syncHttpClient` bean，两个都是 `@Component`，无循环依赖风险。

---

## §7 完成边界与后续

### 本阶段交付范围
- ✅ 4 张新表 DDL + 索引 + 注释
- ✅ 管道 CRUD（含节点 upsert、物理删除、唯一性校验、分页关键字过滤）
- ✅ 任务执行引擎（链式执行、环检测、条件评估 SpEL/JSON DSL、输出摘要提取）
- ✅ 6 类节点（Fetcher / Parser / Chunker / Enhancer / Enricher / Indexer）全部落地
- ✅ 2 类 Fetcher（HTTP URL / 飞书 docx+二进制），File 类型由 `upload()` 直接预置 rawBytes 跳过 FetcherNode
- ✅ LLM 最小抽象（6 新文件，不含流式、不含多厂商路由）
- ✅ Controller `/ingestion/pipelines/**` + `/ingestion/tasks/**` 全部端点
- ❌ 不含前端页面
- ❌ 不含向量检索（阶段 7）
- ❌ 不含 RAG 问答（阶段 7）
- ❌ 不含多厂商 chat 路由、流式调用、Tier→modelId 映射配置（后续阶段按需扩展）

### 已知技术债（本阶段接受，后续清理）
1. `SiliconFlowChatClient` 模型名硬编码 `Qwen/Qwen2.5-7B-Instruct`，应通过配置中心下发各档位 modelId 映射。
2. `JsonResponseParser` 用 hutool 静态 `JSONUtil.parseObj`，不支持 `JavaTimeModule`；蓝图原有同样限制。
3. Enhancer/Enricher 节点每个 LLM 调用都是独立 HTTP 请求，批量场景应考虑并发或 token 复用（非本阶段重点）。

### 后续阶段预告
- **阶段 5**：意图管理（`IntentTreeService` 已在 4a 落地，本阶段无新增）
- **阶段 6**：知识库管理后台（文档启用/禁用、调度等——已完成）
- **阶段 7**：RAG 问答消费链路（向量检索层、查询改写、上下文组装、流式问答）

---

## §附录：65 文件目标路径清单

```
批次 1 · LLM 最小抽象（6）
  rag/infra/enums/Tier.java
  common/convention/ChatMessage.java
  common/convention/ChatRequest.java
  rag/infra/chat/LLMService.java
  rag/infra/util/LLMResponseCleaner.java
  rag/infra/chat/SiliconFlowChatClient.java

批次 2 · domain（18）
  ingestion/domain/enums/SourceType.java
  ingestion/domain/enums/IngestionStatus.java
  ingestion/domain/enums/IngestionNodeType.java
  ingestion/domain/enums/EnhanceType.java
  ingestion/domain/enums/ChunkEnrichType.java
  ingestion/domain/settings/ParserSettings.java
  ingestion/domain/settings/ChunkerSettings.java
  ingestion/domain/settings/EnhancerSettings.java
  ingestion/domain/settings/EnricherSettings.java
  ingestion/domain/settings/IndexerSettings.java
  ingestion/domain/context/IngestionContext.java
  ingestion/domain/context/StructuredDocument.java
  ingestion/domain/context/DocumentSource.java
  ingestion/domain/context/NodeLog.java
  ingestion/domain/result/NodeResult.java
  ingestion/domain/result/IngestionResult.java
  ingestion/domain/pipeline/PipelineDefinition.java
  ingestion/domain/pipeline/NodeConfig.java

批次 3 · dao（8）
  ingestion/dao/entity/IngestionPipelineDO.java
  ingestion/dao/entity/IngestionPipelineNodeDO.java
  ingestion/dao/entity/IngestionTaskDO.java
  ingestion/dao/entity/IngestionTaskNodeDO.java
  ingestion/dao/mapper/IngestionPipelineMapper.java
  ingestion/dao/mapper/IngestionPipelineNodeMapper.java
  ingestion/dao/mapper/IngestionTaskMapper.java
  ingestion/dao/mapper/IngestionTaskNodeMapper.java

批次 4 · util（2）
  ingestion/util/PromptTemplateRenderer.java
  ingestion/util/JsonResponseParser.java

批次 5 · prompt（2）
  ingestion/prompt/EnhancerPromptManager.java
  ingestion/prompt/EnricherPromptManager.java

批次 6 · engine（3）
  ingestion/engine/IngestionEngine.java
  ingestion/engine/ConditionEvaluator.java
  ingestion/engine/NodeOutputExtractor.java

批次 7 · node（7）
  ingestion/node/IngestionNode.java
  ingestion/node/FetcherNode.java
  ingestion/node/ParserNode.java
  ingestion/node/ChunkerNode.java
  ingestion/node/EnhancerNode.java
  ingestion/node/EnricherNode.java
  ingestion/node/IndexerNode.java

批次 8 · strategy/fetcher（4）
  ingestion/strategy/fetcher/DocumentFetcher.java
  ingestion/strategy/fetcher/FetchResult.java
  ingestion/strategy/fetcher/HttpUrlFetcher.java
  ingestion/strategy/fetcher/FeishuFetcher.java

批次 9 · service（4）
  ingestion/service/IngestionPipelineService.java
  ingestion/service/IngestionTaskService.java
  ingestion/service/impl/IngestionPipelineServiceImpl.java
  ingestion/service/impl/IngestionTaskServiceImpl.java

批次 10 · controller（2）
  ingestion/controller/IngestionPipelineController.java
  ingestion/controller/IngestionTaskController.java

批次 11 · vo（4）
  ingestion/controller/vo/IngestionPipelineVO.java
  ingestion/controller/vo/IngestionPipelineNodeVO.java
  ingestion/controller/vo/IngestionTaskVO.java
  ingestion/controller/vo/IngestionTaskNodeVO.java

批次 12 · request（5）
  ingestion/controller/request/IngestionPipelineCreateRequest.java
  ingestion/controller/request/IngestionPipelineUpdateRequest.java
  ingestion/controller/request/IngestionPipelineNodeRequest.java
  ingestion/controller/request/IngestionTaskCreateRequest.java
  ingestion/controller/request/DocumentSourceRequest.java
```

**全部 65 文件 + 4 张表 DDL 已就绪。执行顺序：先跑 DDL，再按批次 1→12 创建文件。**
