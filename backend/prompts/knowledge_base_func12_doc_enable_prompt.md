# 功能12 文档启用/禁用 + chunksEdited 回填 执行提示词

> 复刻蓝本：`E:\IdeaProjects\ragent`（包根 `com.nageoffer.ai.ragent`，多 module）
> 目标工程：`E:\IdeaProjects\testrag\backend`（单 module，包根 `org.example.testrag`）
> 本文件自包含：所有源码已内联，无需再查阅蓝本或其它参考文件。
> 编译：`cd E:\IdeaProjects\testrag\backend; .\mvnw.cmd -DskipTests compile`
> 本阶段交付页面2 文档管理的最后一项功能：**文档启用/禁用**（含向量重建/清理、调度同步、分块状态级联），并顺带补齐分页接口的 `chunksEdited` 回填。
> **不含**新的 DB 表、新的 MQ 消息、新的调度逻辑——全部复用 6.3 / 6.4 / 6.6 已落地的组件。

---

## §0 硬约束与复刻约定（逐条遵守）

1. **删 License 头**：每个文件直接以 `package` 开头。
2. **包名替换**：`com.nageoffer.ai.ragent.*` → `org.example.testrag.*`。
3. **异常替换**：`framework.exception.*` → `common.convention.exception.*`。
4. **永久忽略审计**：`@LogRecord`、`bizChangeLogContext`、`audit` 包一律**不引入**；蓝本中 `bizChangeLogContext.skip()` 对应控制流一律改为等价的直接 `return`。
5. **不简化**守卫 / 校验 / 事务 / 线程边界，保留蓝本注释里的设计理由。
6. **不要新增无关代码**，不要顺手重构已交付文件（除 §3 明确列出的编辑点外）。

### 关键差异（testrag 与蓝本不同，必须按 testrag 现状写）

| 项 | 蓝本 ragent | testrag 现状（本阶段按此写） |
|---|---|---|
| `KnowledgeDocumentServiceImpl` 依赖 | 已注入 `knowledgeChunkService` / `vectorStoreService` / `scheduleService` 等 | testrag **缺 `knowledgeChunkService` 与 `vectorStoreService`**，其余（`transactionOperations`、`vectorTargetResolver`、`scheduleService`、`documentMapper`、`knowledgeBaseMapper`）均已存在 |
| `page()` 方法体 | 直接 `selectPage(...).convert(this::toVO)` | testrag **当前就是这么写的**，本阶段在此之上追加 `chunksEdited` 回填 |
| `toVO()` | `BeanUtil.toBean` + `ingestionSpec` 归一化 | testrag **手写字段映射**，`chunksEdited` 字段已在 VO 存在但 `toVO` 不填充，由 `page()` 统一回填 |
| `KnowledgeDocumentVO.chunksEdited` | 存在 | **已存在**（`private Boolean chunksEdited;`），无需改 VO |
| 审计 `@LogRecord` / `bizChangeLogContext` | 全部方法带 | **一律不引入**；`skip()` 改为直接 `return` |

---

## §1 本阶段目标与层职责

- **启用/禁用端点**：`PATCH /knowledge-base/docs/{docId}/enable?value=true|false`。
- **状态守卫**：文档不存在 → 抛「文档不存在」；`status=running` → 抛「文档正在分块中，无法修改」；已是目标状态 → 幂等 `return`（不重复执行副作用）。
- **启用（enable=true）**：
  1. 在**事务外**调用 `knowledgeChunkService.embedPersistedChunks(docId, target)` 重新向量化已入库分片（避免长事务）；
  2. 事务内：更新 `enabled=1` → `scheduleService.syncScheduleIfExists(...)`（6.6 已交付）→ `knowledgeChunkService.updateEnabledByDocId(...)` → `vectorStoreService.indexDocumentChunks(...)` 重建向量。
- **禁用（enable=false）**：事务内：更新 `enabled=0` → `syncScheduleIfExists` → `updateEnabledByDocId` → `vectorStoreService.deleteDocumentVectors(...)` 清理向量。
- **chunksEdited 回填**：`page()` 分页查询后，按「`t_knowledge_chunk.update_time > create_time + 1s`」判定文档是否被人工编辑过分块，回填到 VO。

---

## §2 现状盘点与决策点

### 2.1 testrag 已存在（**直接复用，不要重写**）

- `knowledge/service/KnowledgeChunkService.java` 已有：
  - `void updateEnabledByDocId(String docId, String kbId, boolean enabled)`
  - `List<EmbeddedChunk> embedPersistedChunks(String docId, VectorTarget target)`
- `knowledge/service/impl/KnowledgeChunkServiceImpl.java` 已实现上述两方法
- `rag/core/vector/VectorStoreService.java` 已有：
  - `void deleteDocumentVectors(String partition, String docId)`
  - `void indexDocumentChunks(String partition, String docId, List<EmbeddedChunk> chunks)`
- `knowledge/service/KnowledgeDocumentScheduleService.java` 已有 `syncScheduleIfExists(KnowledgeDocumentDO)`
- `knowledge/controller/vo/KnowledgeDocumentVO.java` 已有 `private Boolean chunksEdited;`
- `knowledge/dao/mapper/KnowledgeChunkMapper.java`（继承 `BaseMapper<KnowledgeChunkDO>`）
- `KnowledgeDocumentServiceImpl` 已有依赖：`documentMapper`、`knowledgeBaseMapper`、`transactionOperations`、`vectorTargetResolver`、`scheduleService`、`UserContext`

### 2.2 testrag 待建 / 待编辑（本阶段交付）

- `KnowledgeDocumentService` 接口：+ `void enable(String docId, boolean enabled)`
- `KnowledgeDocumentController`：+ `@PatchMapping("/knowledge-base/docs/{docId}/enable")`
- `KnowledgeDocumentServiceImpl`：+ 2 个依赖字段（`knowledgeChunkService`、`vectorStoreService`）、+ `enable(...)`、+ `findEditedDocIds(...)`、`page()` 回填 `chunksEdited`

### 2.3 决策点（已定，按此执行）

- **D1** 启用时的向量重建在**事务外**完成（蓝本设计：embed 耗时较长，避免长事务占用连接），失败则抛异常，不进入事务。
- **D2** 禁用时不重建向量，直接 `deleteDocumentVectors`；若后续重新启用，再走 `embedPersistedChunks` 重建。
- **D3** `enable` 幂等：目标状态与当前状态一致时直接 `return`，不产生任何 DB/向量副作用。
- **D4** `chunksEdited` 判定逻辑：某文档下存在任意一条分块满足 `update_time > create_time + 1s` 即视为「已人工编辑」。
- **D5** 无新增配置、无新增表、无新增 MQ 消息。

---

## §3 文件清单与执行批次

执行顺序：**A → B**，每批结束跑一次编译。

| 批次 | 文件 | 动作 |
|---|---|---|
| **A** | `knowledge/service/KnowledgeDocumentService.java` | 编辑：+`enable` 声明（§4.1） |
| A | `knowledge/controller/KnowledgeDocumentController.java` | 编辑：+`enable` 端点（§4.2） |
| A | `knowledge/service/impl/KnowledgeDocumentServiceImpl.java` | 编辑：+字段、+`enable`、+`findEditedDocIds`、`page()` 回填（§4.3） |
| **B** | `.\mvnw.cmd -DskipTests compile` | 编译验证（§4.4） |

---

## §4 完整源码与编辑指令

### 4.1 `KnowledgeDocumentService.java`（编辑：+1 个方法声明）

在 `executeChunk(String docId)` 声明之后插入：

```java
    /**
     * 启用 / 禁用文档
     *
     * @param docId   文档 ID
     * @param enabled true 启用，false 禁用
     */
    void enable(String docId, boolean enabled);
```

### 4.2 `KnowledgeDocumentController.java`（编辑：+1 个端点）

在 `startChunk` 端点之后插入：

```java
    /**
     * 启用 / 禁用文档
     */
    @PatchMapping("/knowledge-base/docs/{docId}/enable")
    public Result<Void> enable(@PathVariable String docId,
                               @RequestParam("value") boolean enabled) {
        documentService.enable(docId, enabled);
        return Results.success(null);
    }
```

> 注意：testrag 现有端点风格混用 `{doc-id}` 与 `{docId}`，本端点沿用蓝本的 `{docId}`。

### 4.3 `KnowledgeDocumentServiceImpl.java`（编辑：4 处）

#### ① 新增 import（追加到现有 import 块）

```java
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.knowledge.service.KnowledgeChunkService;
import org.example.testrag.rag.core.vector.VectorStoreService;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
```

> 若 `java.util.List` / `java.util.stream.Collectors` 已存在则跳过。

#### ② 新增 2 个依赖字段（追加到现有 `private final` 字段块末尾）

```java
    private final KnowledgeChunkService knowledgeChunkService;
    private final VectorStoreService vectorStoreService;
```

#### ③ 新增 `enable(...)` 与 `findEditedDocIds(...)`（放在 `toVO` 方法之后、类结尾之前）

```java
    @Override
    public void enable(String docId, boolean enabled) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }

        // 禁止在文档分块运行时修改
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块中，无法修改");
        }

        // 如果已经是目标状态，直接返回（幂等，无审计跳过语义）
        int targetEnabled = enabled ? 1 : 0;
        if (documentDO.getEnabled() != null && documentDO.getEnabled() == targetEnabled) {
            return;
        }

        // 提前查知识库，两个分支都需要，避免重复查询
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        if (kbDO == null) {
            throw new ClientException("知识库不存在");
        }
        String collectionName = kbDO.getCollectionName();

        // 启用时：embed 耗时较长，在事务外提前执行，避免长事务占用连接
        List<EmbeddedChunk> vectorChunks = Collections.emptyList();
        if (enabled) {
            // 向量文本取库里那份，不用展示文本重新组装——否则章节路径与表格 KV 渲染会静默丢失
            vectorChunks = knowledgeChunkService.embedPersistedChunks(docId, vectorTargetResolver.resolve(kbDO));
            if (CollUtil.isEmpty(vectorChunks)) {
                log.warn("启用文档时未找到任何 Chunk，仅更新启用状态并跳过向量重建，docId={}", docId);
            }
        }

        final List<EmbeddedChunk> finalEmbeddedChunks = vectorChunks;
        transactionOperations.executeWithoutResult(status -> {
            documentDO.setEnabled(targetEnabled);
            documentDO.setUpdatedBy(UserContext.getUsername());
            documentMapper.updateById(documentDO);
            scheduleService.syncScheduleIfExists(documentDO);
            knowledgeChunkService.updateEnabledByDocId(docId, kbDO.getId(), enabled);

            if (!enabled) {
                vectorStoreService.deleteDocumentVectors(collectionName, docId);
            } else if (CollUtil.isNotEmpty(finalEmbeddedChunks)) {
                vectorStoreService.indexDocumentChunks(collectionName, docId, finalEmbeddedChunks);
            }
        });
    }

    /**
     * 找出分页结果中「分块被人工编辑过」的文档 ID
     * <p>
     * 判定口径：分块 update_time 比 create_time 晚 1 秒以上，即视为被人工编辑过
     */
    private Set<String> findEditedDocIds(List<String> docIds) {
        if (docIds == null || docIds.isEmpty()) {
            return Collections.emptySet();
        }
        QueryWrapper<KnowledgeChunkDO> wrapper = new QueryWrapper<>();
        wrapper.select("DISTINCT doc_id")
                .in("doc_id", docIds)
                .apply("update_time > create_time + INTERVAL '1 second'");
        return chunkMapper.selectObjs(wrapper).stream()
                .map(String::valueOf)
                .collect(Collectors.toSet());
    }
```

> 同时需要注入 `KnowledgeChunkMapper`：在字段块中追加
> ```java
>     private final KnowledgeChunkMapper chunkMapper;
> ```
> 若类中已有同名字段则跳过（当前没有）。

#### ④ `page(...)` 方法体替换（回填 chunksEdited）

将现有：

```java
        Page<KnowledgeDocumentDO> page = new Page<>(requestParam.getCurrent(), requestParam.getSize());
        return documentMapper.selectPage(page, queryWrapper)
                .convert(this::toVO);
```

替换为：

```java
        Page<KnowledgeDocumentDO> page = new Page<>(requestParam.getCurrent(), requestParam.getSize());
        IPage<KnowledgeDocumentVO> result = documentMapper.selectPage(page, queryWrapper)
                .convert(this::toVO);

        List<String> docIds = result.getRecords().stream()
                .map(KnowledgeDocumentVO::getId)
                .collect(Collectors.toList());
        Set<String> editedDocIds = findEditedDocIds(docIds);
        result.getRecords().forEach(vo -> vo.setChunksEdited(editedDocIds.contains(vo.getId())));

        return result;
```

> 注意：替换后方法返回类型仍为 `IPage<KnowledgeDocumentVO>`，无需改签名。

### 4.4 编译验证

```powershell
cd E:\IdeaProjects\testrag\backend
.\mvnw.cmd -DskipTests compile
```

预期 `BUILD SUCCESS`。若报 `cannot find symbol: chunkMapper`，检查 §4.3③ 的字段注入是否已加。

---

## §5 配置与依赖

- **无新增配置**。
- **无新增 Maven 依赖**：`CollUtil` 来自 hutool-all（已具备）；`VectorStoreService` / `KnowledgeChunkService` 均为已有 Spring bean。
- **无循环依赖风险**：`KnowledgeDocumentServiceImpl` 新增依赖 `KnowledgeChunkService`，而 `KnowledgeChunkServiceImpl` 只依赖 `KnowledgeDocumentMapper`（不依赖 `KnowledgeDocumentService`）。

---

## §6 验收步骤

1. **编译**：`.\mvnw.cmd -DskipTests compile` → BUILD SUCCESS。
2. **启用/禁用端点存在**：`PATCH /knowledge-base/docs/{docId}/enable?value=true` 返回 200。
3. **幂等**：对已是启用状态的文档再次 `value=true` → 返回 200，且 `t_knowledge_document.enabled` 不变、向量库无新增写入、无调度变更。
4. **RUNNING 守卫**：手动把文档置 `status=running` 后调用 enable → 返回「文档正在分块中，无法修改」。
5. **禁用流程**：对已分块成功的文档 `value=false` → `t_knowledge_document.enabled=0`；`t_knowledge_chunk.enabled=0`；向量库该 docId 向量被清空；若该文档有调度记录，`t_knowledge_document_schedule.enabled` 同步为 0。
6. **启用流程**：对禁用文档 `value=true` → `enabled=1`；`t_knowledge_chunk.enabled=1`；向量库重新写入该文档全部启用分块；调度记录恢复 `enabled=1`（若 cron 合法）。
7. **无分块启用**：对未分块文档 `value=true` → 仅更新 `enabled=1`，向量库无写入（日志出现「未找到任何 Chunk」）。
8. **chunksEdited**：先分页查询文档列表，记录某文档 `chunksEdited=false`；对该文档任一分块执行 `PUT /knowledge-base/docs/{docId}/chunks/{chunkId}` 修改内容；再次分页查询 → 该文档 `chunksEdited=true`。

---

## §7 完成边界与后续

**本阶段完成即**：
- 页面2 文档管理功能 6-17 **全部闭环**（含功能12 启用/禁用）。
- `chunksEdited` 回填生效，前端可据此展示「已人工编辑」标识。
- 启用/禁用与 6.6 调度状态联动正确（`syncScheduleIfExists`）。

**本阶段明确不含（留待后续）**：
- **调度执行记录查询端点**：`t_knowledge_document_schedule_exec` 的列表/详情 API。
- **Pipeline 数据通道**：`ingestion` 包（蓝本 61 个文件）仍未开始。
- **RAG 问答消费链路**：检索、改写、意图树、MCP、对话记忆、流式问答等（蓝本 `rag` 包主体）。
- **运营可观测**：trace / eval / admin Dashboard。

**下一步建议**：进入 **Pipeline 数据通道**（蓝本 `ingestion` 模块）或 **RAG 问答链路**（蓝本 `rag` 包），两者均为全新大模块；如需小步快跑，也可先做「调度执行记录查询端点」收尾。
