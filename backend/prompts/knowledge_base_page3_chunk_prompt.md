# 复刻提示词：页面3 Chunk 管理（功能 18–23）

> 目标：在 **testrag**（`E:\IdeaProjects\testrag\backend`，单 module，包根 `org.example.testrag`）复刻 **ragent**（`E:\IdeaProjects\ragent`，多 module，包根 `com.nageoffer.ai.ragent`）的「页面3 Chunk 管理」。
> 本文自包含：**所有源码已内联**，无需再查阅蓝本或其它文件，按 §3 批次顺序复制即可。

---

## §0 硬约束（必须遵守）

1. **不简化**：守卫/事务/状态机/校验/边界（500 上限、文档启用守卫、RUNNING 竞态防护、无效 ID 检测）100% 保留。
2. **删 License 头**：所有文件直接从 `package` 起头，不保留 Apache License 注释块。
3. **包名映射**：`com.nageoffer.ai.ragent.*` → `org.example.testrag.*`；`framework.exception.ClientException` → `org.example.testrag.common.convention.exception.ClientException`；`framework.web.Results` → `org.example.testrag.common.convention.result.Results`。
4. **永久忽略 `@LogRecord` 与 `bizChangeLogContext`**：不引入 mzt-biz-log；所有 `@LogRecord` 注解、`import ...audit.*`、`bizChangeLogContext.put(...)` / `.skip()` 一律**删除**。但 `.skip()` 原本承担**提前返回**的控制流，删除后要**保留等价 `return;`**（详见 §4-11 注释）。
5. **返回结构**：`Result<...>` / `Results.success()`（testrag `Results` 有无参重载，等价 ragent `Results.success()`）。
6. **逻辑删除**：`deleted` @TableLogic；MyBatis-Plus 自动填充 create/update_time；分页依赖已注册的 `PaginationInnerInterceptor`（已就绪）。
7. **只出提示词不改文件**：用户复制落地，不要用工具直接改 testrag 源码。

---

## §1 这一层在做什么

页面3 = 某文档下的**分块（Chunk）管理**，对应 ragent `KnowledgeChunkController` 的 6 个端点：

| 功能 | 端点 | 要点 |
|---|---|---|
| 18 | `GET /knowledge-base/docs/{doc-id}/chunks` | 分页（`enabled` 过滤），`chunk_index` 升序 |
| 19 | `POST /knowledge-base/docs/{doc-id}/chunks` | 文档须 enabled=1 且非 RUNNING；落库 + 同步写向量 + `chunk_count+1` |
| 20 | `PUT /knowledge-base/docs/{doc-id}/chunks/{chunk-id}` | 正文变更才写；同步改 `content_hash/char_count/token_count/embedding_text` + 更新向量 |
| 21 | `DELETE /knowledge-base/docs/{doc-id}/chunks/{chunk-id}` | 逻辑删除 + `chunk_count-1`（下限 0）+ 删向量 |
| 22 | `PATCH .../chunks/{chunk-id}/enable?value=` | 单条启停；启用前须文档已启用；启用=写向量 / 禁用=删向量 |
| 23 | `PATCH .../chunks/batch-enable?value=` | body `{chunkIds}`；上限 500；空列表拒绝；仅对状态待变更者处理；事务内 DB+向量同成功或同失败 |

**核心不变量**：`embedding_text` 是「重建向量的唯一正确来源」，人工编辑正文时必须与 `content` 同步更新，否则换模型重嵌入时会用到错文本。

---

## §2 决策点（已定，照做）

- **D1 建表归属本阶段**：`t_knowledge_chunk` 表 + `KnowledgeChunkDO` + `KnowledgeChunkMapper` 由本阶段创建（页面3 CRUD 直接依赖）。ragent 的 `RelationalChunkSink`（摄取侧写入）**留到 6.4**，届时复用本阶段 DO/Mapper，本阶段不建。
- **D2 补 `VectorTargetResolver`**：testrag 尚无此组件。照搬 ragent `knowledge/support/VectorTargetResolver`，把配置类换成 testrag 的 `RagDefaultProperties`（字段 `dimension`）。缺模型/缺维度直接抛 `ClientException`，**不回落默认值**。
- **D3 补 `TokenCounterService`**：testrag 尚无。照搬 ragent `infra-ai/token`（接口 + 启发式实现），落在 testrag `rag/infra/token`（与既有 `rag/infra/{embedding,vlm}` 同构）。
- **D4 不搬 `ChunkMetadataResolver`**：它是**检索侧**上下文组装用的，不属页面3。本阶段不做。
- **D5 事务边界**：`create/update/delete/enableChunk/updateEnabledByDocId/deleteByDocId` 标 `@Transactional(rollbackFor=Exception.class)`；`batchToggleEnabled` **不标**方法级事务，用注入的 `TransactionOperations` 手动包裹 DB+向量（与蓝本一致）；`embedPersistedChunks` 只读，无事务。
- **D6 接口完整性**：`KnowledgeChunkService` 必须实现全部 8 个方法，含 `updateEnabledByDocId` / `embedPersistedChunks` / `deleteByDocId`（供后续「功能12 文档启停」「文档删除级联」接入），本阶段不做调用方接线。
- **D7 契约复用**：`SecureUtil.sha256`（hutool）、`BeanUtil.toBean`（DO→VO，hutool 自动 `Date`→`LocalDateTime`）、`CollUtil`、`Assert.notNull(x, () -> new ClientException(...))`（testrag 已有同款用法）。

---

## §3 文件清单与批次表

全部为**新增文件**，无对外部文件的修改。

| 批次 | # | 文件（相对 `backend/src/main`） | 说明 |
|---|---|---|---|
| A 地基 | 1 | `resources/db/t_knowledge_chunk.sql` | 建表 |
| A | 2 | `java/org/example/testrag/knowledge/dao/entity/KnowledgeChunkDO.java` | 实体 |
| A | 3 | `java/org/example/testrag/knowledge/dao/mapper/KnowledgeChunkMapper.java` | Mapper |
| A | 4 | `java/org/example/testrag/knowledge/support/VectorTargetResolver.java` | **补件** D2 |
| A | 5 | `java/org/example/testrag/rag/infra/token/TokenCounterService.java` | **补件** D3 |
| A | 6 | `java/org/example/testrag/rag/infra/token/HeuristicTokenCounterService.java` | **补件** D3 |
| B 契约 | 7 | `java/org/example/testrag/knowledge/controller/vo/KnowledgeChunkVO.java` | VO |
| B | 8 | `java/org/example/testrag/knowledge/controller/request/KnowledgeChunkCreateRequest.java` | Request |
| B | 9 | `java/org/example/testrag/knowledge/controller/request/KnowledgeChunkUpdateRequest.java` | Request |
| B | 10 | `java/org/example/testrag/knowledge/controller/request/KnowledgeChunkPageRequest.java` | Request |
| B | 11 | `java/org/example/testrag/knowledge/controller/request/KnowledgeChunkBatchRequest.java` | Request |
| C 服务 | 12 | `java/org/example/testrag/knowledge/service/KnowledgeChunkService.java` | 接口 |
| C | 13 | `java/org/example/testrag/knowledge/service/impl/KnowledgeChunkServiceImpl.java` | 实现（去审计） |
| D 入口 | 14 | `java/org/example/testrag/knowledge/controller/KnowledgeChunkController.java` | Controller |
| 验收 | 15 | — | 见 §6 |

执行顺序：A → 编译 → B → 编译 → C → 编译 → D → 编译 → §6。

---

## §4 完整源码

### 4-1. `resources/db/t_knowledge_chunk.sql`

```sql
-- RAG 知识库文档分块表（t_knowledge_chunk）
-- embedding_text: 向量文本（章节路径 + 正文），重建向量的唯一正确来源，切勿用 content 重算
-- content_hash: sha256 幂等/去重；char_count/token_count: 统计
-- deleted: 逻辑删除标记（配合 MyBatis-Plus @TableLogic）
CREATE TABLE IF NOT EXISTS t_knowledge_chunk (
    id             VARCHAR(20)  NOT NULL PRIMARY KEY,
    kb_id          VARCHAR(20)  NOT NULL,
    doc_id         VARCHAR(20)  NOT NULL,
    chunk_index    INTEGER      NOT NULL DEFAULT 0,
    content        TEXT         NOT NULL,
    content_hash   VARCHAR(64),
    char_count     INTEGER      DEFAULT 0,
    token_count    INTEGER      DEFAULT 0,
    embedding_text TEXT,
    enabled        SMALLINT     NOT NULL DEFAULT 1,
    created_by     VARCHAR(20)  NOT NULL,
    updated_by     VARCHAR(20),
    create_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted        SMALLINT     NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_kc_doc_id ON t_knowledge_chunk (doc_id);
CREATE INDEX IF NOT EXISTS idx_kc_kb_id  ON t_knowledge_chunk (kb_id);
COMMENT ON TABLE t_knowledge_chunk IS 'RAG 知识库文档分块表';
```

### 4-2. `knowledge/dao/entity/KnowledgeChunkDO.java`

```java
package org.example.testrag.knowledge.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * RAG 知识库文档分块表实体
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_knowledge_chunk")
public class KnowledgeChunkDO {

    /**
     * ID
     */
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 知识库ID
     */
    private String kbId;

    /**
     * 文档ID
     */
    private String docId;

    /**
     * 分块序号（从0开始）
     */
    private Integer chunkIndex;

    /**
     * 分块正文内容
     */
    private String content;

    /**
     * 内容哈希（用于幂等/去重）
     */
    private String contentHash;

    /**
     * 字符数（可用于统计/调参）
     */
    private Integer charCount;

    /**
     * Token数（可选）
     */
    private Integer tokenCount;

    /**
     * 向量文本：章节路径 + 正文
     * <p>
     * 落库不是为了展示——它是重建向量的唯一正确来源：结构信息（章节路径、表格的 {@code 列名: 值}
     * 渲染、图片去 URL 后的描述）只存在于这一列，用 content 重算会静默丢掉它们
     */
    private String embeddingText;

    /**
     * 是否启用 0：禁用 1：启用
     */
    private Integer enabled;

    /**
     * 创建人
     */
    private String createdBy;

    /**
     * 修改人
     */
    private String updatedBy;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    /**
     * 是否删除 0：正常 1：删除
     */
    @TableLogic
    private Integer deleted;
}
```

### 4-3. `knowledge/dao/mapper/KnowledgeChunkMapper.java`

```java
package org.example.testrag.knowledge.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.example.testrag.knowledge.dao.entity.KnowledgeChunkDO;

public interface KnowledgeChunkMapper extends BaseMapper<KnowledgeChunkDO> {
}
```

### 4-4. `knowledge/support/VectorTargetResolver.java`

> 说明：ragent 用 `RAGDefaultProperties`，testrag 对应类为 `RagDefaultProperties`（`config` 包，字段 `dimension`）。其余逻辑照搬。

```java
package org.example.testrag.knowledge.support;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.config.RagDefaultProperties;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 向量落点派生：知识库配置（L2）+ 部署配置（L1）→ {@link VectorTarget}
 * <p>
 * 单独成一个组件是为了让"落点身份怎么算出来"只有一个产生地。原先每个写向量的调用点各自从知识库
 * 取模型、各自决定要不要回落系统默认，于是上传路径用知识库配置的模型、管道路径用系统默认模型，
 * 同一个分区里混进了两种语义空间的向量
 */
@Component
@RequiredArgsConstructor
public class VectorTargetResolver {

    private final RagDefaultProperties ragDefaultProperties;

    /**
     * 派生落点，缺配置直接失败而不是回落默认值
     */
    public VectorTarget resolve(KnowledgeBaseDO kbDO) {
        if (kbDO == null) {
            throw new ClientException("知识库不存在");
        }
        if (!StringUtils.hasText(kbDO.getEmbeddingModel())) {
            throw new ClientException("知识库未配置嵌入模型：kbId=" + kbDO.getId());
        }
        Integer dimension = ragDefaultProperties.getDimension();
        if (dimension == null || dimension <= 0) {
            throw new ClientException("部署未配置向量维度 rag.default.dimension");
        }
        return new VectorTarget(kbDO.getCollectionName(), kbDO.getEmbeddingModel(), dimension);
    }
}
```

### 4-5. `rag/infra/token/TokenCounterService.java`

```java
package org.example.testrag.rag.infra.token;

/**
 * Token 统计服务接口
 */
public interface TokenCounterService {

    /**
     * 统计文本的 Token 数
     *
     * @param text 文本内容
     * @return Token 数（无法计算时返回 null）
     */
    Integer countTokens(String text);
}
```

### 4-6. `rag/infra/token/HeuristicTokenCounterService.java`

```java
package org.example.testrag.rag.infra.token;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 轻量 Token 估算服务
 */
@Service
public class HeuristicTokenCounterService implements TokenCounterService {

    @Override
    public Integer countTokens(String text) {
        if (!StringUtils.hasText(text)) {
            return 0;
        }

        int asciiCount = 0;
        int cjkCount = 0;
        int otherCount = 0;

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch)) {
                continue;
            }
            if (ch <= 0x7F) {
                asciiCount++;
            } else if (isCjk(ch)) {
                cjkCount++;
            } else {
                otherCount++;
            }
        }

        int asciiTokens = (asciiCount + 3) / 4; // 英文等按 4 字符约 1 token
        int otherTokens = (otherCount + 1) / 2; // 其他字符按 2 字符约 1 token
        int total = asciiTokens + cjkCount + otherTokens;
        return Math.max(total, 1);
    }

    private boolean isCjk(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_C
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_D
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_E
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_F
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS_SUPPLEMENT
                || block == Character.UnicodeBlock.CJK_RADICALS_SUPPLEMENT
                || block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || block == Character.UnicodeBlock.HIRAGANA
                || block == Character.UnicodeBlock.KATAKANA
                || block == Character.UnicodeBlock.KATAKANA_PHONETIC_EXTENSIONS
                || block == Character.UnicodeBlock.HANGUL_SYLLABLES
                || block == Character.UnicodeBlock.HANGUL_JAMO
                || block == Character.UnicodeBlock.HANGUL_COMPATIBILITY_JAMO;
    }
}
```

### 4-7. `knowledge/controller/vo/KnowledgeChunkVO.java`

```java
package org.example.testrag.knowledge.controller.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库 Chunk 视图对象
 */
@Data
public class KnowledgeChunkVO {

    /**
     * ID
     */
    private String id;

    /**
     * 知识库ID
     */
    private String kbId;

    /**
     * 文档ID
     */
    private String docId;

    /**
     * 分块序号（从0开始）
     */
    private Integer chunkIndex;

    /**
     * 分块正文内容
     */
    private String content;

    /**
     * 内容哈希（用于幂等/去重）
     */
    private String contentHash;

    /**
     * 字符数
     */
    private Integer charCount;

    /**
     * Token数
     */
    private Integer tokenCount;

    /**
     * 是否启用 0：禁用 1：启用
     */
    private Integer enabled;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
```

### 4-8. `knowledge/controller/request/KnowledgeChunkCreateRequest.java`

```java
package org.example.testrag.knowledge.controller.request;

import lombok.Data;

/**
 * 知识库 Chunk 创建请求
 */
@Data
public class KnowledgeChunkCreateRequest {

    /**
     * 分块正文内容
     */
    private String content;

    /**
     * 下标
     */
    private Integer index;

    /**
     * 分块 ID
     */
    private String chunkId;
}
```

### 4-9. `knowledge/controller/request/KnowledgeChunkUpdateRequest.java`

```java
package org.example.testrag.knowledge.controller.request;

import lombok.Data;

/**
 * 知识库 Chunk 更新请求
 */
@Data
public class KnowledgeChunkUpdateRequest {

    /**
     * 分块正文内容
     */
    private String content;
}
```

### 4-10. `knowledge/controller/request/KnowledgeChunkPageRequest.java`

```java
package org.example.testrag.knowledge.controller.request;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;

@Data
public class KnowledgeChunkPageRequest extends Page {

    private Integer enabled;
}
```

### 4-11. `knowledge/controller/request/KnowledgeChunkBatchRequest.java`

```java
package org.example.testrag.knowledge.controller.request;

import lombok.Data;

import java.util.List;

/**
 * 知识库 Chunk 批量操作请求
 */
@Data
public class KnowledgeChunkBatchRequest {

    /**
     * Chunk ID 列表（可选，不传则操作文档下所有 chunk）
     */
    private List<String> chunkIds;
}
```

### 4-12. `knowledge/service/KnowledgeChunkService.java`

```java
package org.example.testrag.knowledge.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkBatchRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkCreateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkPageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkUpdateRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeChunkVO;

import java.util.List;

/**
 * 知识库分片服务接口
 */
public interface KnowledgeChunkService {

    /**
     * 分页查询指定文档的分片列表
     */
    IPage<KnowledgeChunkVO> pageQuery(String docId, KnowledgeChunkPageRequest requestParam);

    /**
     * 为指定文档新增分片
     */
    KnowledgeChunkVO create(String docId, KnowledgeChunkCreateRequest requestParam);

    /**
     * 更新指定文档的特定分片内容
     */
    void update(String docId, String chunkId, KnowledgeChunkUpdateRequest requestParam);

    /**
     * 删除指定文档的特定分片
     */
    void delete(String docId, String chunkId);

    /**
     * 启用或禁用单个分片
     */
    void enableChunk(String docId, String chunkId, boolean enabled);

    /**
     * 批量启用或禁用文档分片
     *
     * @param requestParam 批量处理请求参数（为空表示操作全部）
     */
    void batchToggleEnabled(String docId, KnowledgeChunkBatchRequest requestParam, boolean enabled);

    /**
     * 根据文档 ID 批量更新所有分片的启用状态
     *
     * @param kbId 知识库 ID（用于日志，避免重复查询）
     */
    void updateEnabledByDocId(String docId, String kbId, boolean enabled);

    /**
     * 把文档已入库的所有分片重新向量化：文档启用时重建向量用
     * <p>
     * 不经过控制层 VO——向量文本是索引侧的内在数据，不对外暴露
     */
    List<EmbeddedChunk> embedPersistedChunks(String docId, VectorTarget target);

    /**
     * 删除指定文档的所有分片
     */
    void deleteByDocId(String docId);
}
```

### 4-13. `knowledge/service/impl/KnowledgeChunkServiceImpl.java`

> **去审计要点（务必逐条核对）**：
> - 删除 `import com.mzt.logapi...`、`import ...audit...`、`import cn.hutool.core.util.StrUtil`（未使用）、`import java.util.ArrayList`（未使用）。
> - 删除所有 `@LogRecord(...)` 注解块、`bizChangeLogContext` 字段、`bizChangeLogContext.put(...)`。
> - 原 `bizChangeLogContext.skip(); return;` → 仅保留 `return;`（两处：update 内容无变化、enableChunk 状态无变化、batch 目标为空）。
> - 删除仅服务快照的 `KnowledgeChunkDO before = BeanUtil.copyProperties(...)` 局部变量，以及 create/update 中未被使用的 `String embeddingModel = kbDO.getEmbeddingModel();`。
> - **其余逻辑（含守卫顺序、`@Transactional`、`TransactionOperations`、`setSql` 计数维护、向量同步）一字不改。**

```java
package org.example.testrag.knowledge.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.lang.Assert;
import cn.hutool.crypto.SecureUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.chunk.model.Chunk;
import org.example.testrag.core.chunk.model.ChunkAssembler;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.core.ingest.embed.ChunkEmbeddingService;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkBatchRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkCreateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkPageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkUpdateRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeChunkVO;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeChunkDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeChunkMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.enums.DocumentStatus;
import org.example.testrag.knowledge.service.KnowledgeChunkService;
import org.example.testrag.knowledge.support.VectorTargetResolver;
import org.example.testrag.rag.core.vector.VectorStoreService;
import org.example.testrag.rag.infra.token.TokenCounterService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 知识库 Chunk 服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeChunkServiceImpl implements KnowledgeChunkService {

    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final ChunkEmbeddingService chunkEmbeddingService;
    private final VectorTargetResolver vectorTargetResolver;
    private final TokenCounterService tokenCounterService;
    private final VectorStoreService vectorStoreService;
    private final TransactionOperations transactionOperations;

    @Override
    public IPage<KnowledgeChunkVO> pageQuery(String docId, KnowledgeChunkPageRequest requestParam) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        Assert.notNull(documentDO, () -> new ClientException("文档不存在"));

        LambdaQueryWrapper<KnowledgeChunkDO> queryWrapper = new LambdaQueryWrapper<KnowledgeChunkDO>()
                .eq(KnowledgeChunkDO::getDocId, docId)
                .eq(requestParam.getEnabled() != null, KnowledgeChunkDO::getEnabled, requestParam.getEnabled())
                .orderByAsc(KnowledgeChunkDO::getChunkIndex);

        Page<KnowledgeChunkDO> page = new Page<>(requestParam.getCurrent(), requestParam.getSize());
        IPage<KnowledgeChunkDO> result = chunkMapper.selectPage(page, queryWrapper);
        return result.convert(each -> BeanUtil.toBean(each, KnowledgeChunkVO.class));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeChunkVO create(String docId, KnowledgeChunkCreateRequest requestParam) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        Assert.notNull(documentDO, () -> new ClientException("文档不存在"));
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块处理中，暂不支持新增 Chunk");
        }
        if (!Integer.valueOf(1).equals(documentDO.getEnabled())) {
            throw new ClientException("文档未启用，暂不支持新增 Chunk");
        }

        String content = requestParam.getContent();
        Assert.notBlank(content, () -> new ClientException("Chunk 内容不能为空"));

        KnowledgeChunkDO latest = chunkMapper.selectOne(
                Wrappers.lambdaQuery(KnowledgeChunkDO.class)
                        .eq(KnowledgeChunkDO::getDocId, docId)
                        .orderByDesc(KnowledgeChunkDO::getChunkIndex)
                        .last("LIMIT 1")
        );
        int chunkIndex = requestParam.getIndex() != null
                ? requestParam.getIndex()
                : (latest != null ? latest.getChunkIndex() + 1 : 0);

        String contentHash = SecureUtil.sha256(content);
        int charCount = content.length();
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        String collectionName = kbDO.getCollectionName();
        Integer tokenCount = resolveTokenCount(content);

        KnowledgeChunkDO chunkDO = KnowledgeChunkDO.builder()
                .id(requestParam.getChunkId())
                .kbId(documentDO.getKbId())
                .docId(docId)
                .chunkIndex(chunkIndex)
                .content(content)
                .contentHash(contentHash)
                .charCount(charCount)
                .tokenCount(tokenCount)
                // 人工块没有结构信息，向量文本等于正文；显式写下而不是留空，重建时才不必猜
                .embeddingText(content)
                .enabled(1)
                .createdBy(UserContext.getUsername())
                .updatedBy(UserContext.getUsername())
                .build();

        chunkMapper.insert(chunkDO);
        log.info("新增 Chunk 成功, kbId={}, docId={}, chunkId={}, chunkIndex={}", documentDO.getKbId(), docId, chunkDO.getId(), chunkIndex);

        documentMapper.update(Wrappers.lambdaUpdate(KnowledgeDocumentDO.class)
                .eq(KnowledgeDocumentDO::getId, docId)
                .setSql("chunk_count = chunk_count + 1"));

        // 同步写入向量库
        syncChunkToVector(collectionName, docId, chunkDO, vectorTargetResolver.resolve(kbDO));

        return BeanUtil.toBean(chunkDO, KnowledgeChunkVO.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(String docId, String chunkId, KnowledgeChunkUpdateRequest requestParam) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        Assert.notNull(documentDO, () -> new ClientException("文档不存在"));
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块处理中，暂不支持修改 Chunk");
        }

        KnowledgeChunkDO chunkDO = chunkMapper.selectById(chunkId);
        Assert.notNull(chunkDO, () -> new ClientException("Chunk 不存在"));
        Assert.isTrue(chunkDO.getDocId().equals(docId), () -> new ClientException("Chunk 不属于该文档"));

        String newContent = requestParam.getContent();
        Assert.notBlank(newContent, () -> new ClientException("Chunk 内容不能为空"));

        if (newContent.equals(chunkDO.getContent())) {
            return;
        }

        chunkDO.setContent(newContent);
        chunkDO.setContentHash(SecureUtil.sha256(newContent));
        chunkDO.setCharCount(newContent.length());
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        String collectionName = kbDO.getCollectionName();
        chunkDO.setTokenCount(resolveTokenCount(newContent));
        // 向量文本必须跟着正文一起改：否则向量按新正文更新、库里那份还是旧文本，下次重建就用错的文本
        chunkDO.setEmbeddingText(newContent);
        chunkDO.setUpdatedBy(UserContext.getUsername());

        chunkMapper.updateById(chunkDO);

        log.info("更新 Chunk 成功, kbId={}, docId={}, chunkId={}", documentDO.getKbId(), docId, chunkId);

        // 同步向量数据库
        vectorStoreService.updateChunk(collectionName, docId,
                embedPersisted(List.of(chunkDO), vectorTargetResolver.resolve(kbDO)).get(0));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String docId, String chunkId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        Assert.notNull(documentDO, () -> new ClientException("文档不存在"));
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块处理中，暂不支持删除 Chunk");
        }

        KnowledgeChunkDO chunkDO = chunkMapper.selectById(chunkId);
        Assert.notNull(chunkDO, () -> new ClientException("Chunk 不存在"));
        Assert.isTrue(chunkDO.getDocId().equals(docId), () -> new ClientException("Chunk 不属于该文档"));

        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        Assert.notNull(kbDO, () -> new ServiceException("知识库不存在"));
        String collectionName = kbDO.getCollectionName();

        chunkMapper.deleteById(chunkId);

        documentMapper.update(Wrappers.lambdaUpdate(KnowledgeDocumentDO.class)
                .eq(KnowledgeDocumentDO::getId, docId)
                .setSql("chunk_count = CASE WHEN chunk_count > 0 THEN chunk_count - 1 ELSE 0 END"));

        log.info("删除 Chunk 成功, kbId={}, docId={}, chunkId={}", documentDO.getKbId(), docId, chunkId);

        deleteChunkFromVector(collectionName, chunkId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void enableChunk(String docId, String chunkId, boolean enabled) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        Assert.notNull(documentDO, () -> new ClientException("文档不存在"));
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块处理中，暂不支持修改 Chunk 状态");
        }
        validateDocumentEnabledForChunkEnable(documentDO, enabled);

        KnowledgeChunkDO chunkDO = chunkMapper.selectById(chunkId);
        Assert.notNull(chunkDO, () -> new ClientException("Chunk 不存在"));
        Assert.isTrue(chunkDO.getDocId().equals(docId), () -> new ClientException("Chunk 不属于该文档"));

        // 如果状态没变，直接返回
        int enabledValue = enabled ? 1 : 0;
        if (chunkDO.getEnabled().equals(enabledValue)) {
            return;
        }

        chunkDO.setEnabled(enabledValue);
        chunkDO.setUpdatedBy(UserContext.getUsername());
        chunkMapper.updateById(chunkDO);

        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        String collectionName = kbDO.getCollectionName();
        log.info("{}Chunk 成功, kbId={}, docId={}, chunkId={}", enabled ? "启用" : "禁用", documentDO.getKbId(), docId, chunkId);

        if (enabled) {
            syncChunkToVector(collectionName, docId, chunkDO, vectorTargetResolver.resolve(kbDO));
        } else {
            deleteChunkFromVector(collectionName, chunkId);
        }
    }

    @Override
    public void batchToggleEnabled(String docId, KnowledgeChunkBatchRequest requestParam, boolean enabled) {
        if (requestParam == null || CollUtil.isEmpty(requestParam.getChunkIds())) {
            throw new ClientException("请指定需要操作的 Chunk，全量启用/禁用请使用文档启用接口");
        }
        List<String> requestedIds = requestParam.getChunkIds();
        if (requestedIds.size() > 500) {
            throw new ClientException("单次批量操作 Chunk 数量不能超过 500");
        }

        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        Assert.notNull(documentDO, () -> new ClientException("文档不存在"));
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块处理中，暂不支持批量修改 Chunk 状态");
        }
        validateDocumentEnabledForChunkEnable(documentDO, enabled);

        List<KnowledgeChunkDO> found = chunkMapper.selectByIds(requestedIds);
        if (found.size() != requestedIds.size()) {
            throw new ClientException("存在无效的 Chunk ID，请求 " + requestedIds.size() + " 个，实际找到 " + found.size() + " 个");
        }
        found.forEach(c -> {
            if (!c.getDocId().equals(docId)) {
                throw new ClientException("Chunk " + c.getId() + " 不属于文档 " + docId);
            }
        });
        List<String> targetIds = found.stream().map(KnowledgeChunkDO::getId).collect(Collectors.toList());

        if (CollUtil.isEmpty(targetIds)) {
            return;
        }

        int enabledValue = enabled ? 1 : 0;
        List<KnowledgeChunkDO> needUpdateChunks = chunkMapper.selectList(
                new LambdaQueryWrapper<KnowledgeChunkDO>()
                        .in(KnowledgeChunkDO::getId, targetIds)
                        .ne(KnowledgeChunkDO::getEnabled, enabledValue)
        );
        List<String> needUpdateIds = needUpdateChunks.stream().map(KnowledgeChunkDO::getId).collect(Collectors.toList());

        if (CollUtil.isEmpty(needUpdateIds)) {
            throw new ClientException(enabled ? "所有 Chunk 已全部启用，无需重复操作" : "所有 Chunk 已全部禁用，无需重复操作");
        }

        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        String collectionName = kbDO.getCollectionName();

        if (enabled) {
            List<EmbeddedChunk> vectorChunks = embedPersisted(needUpdateChunks, vectorTargetResolver.resolve(kbDO));

            transactionOperations.executeWithoutResult(status -> {
                chunkMapper.update(
                        Wrappers.lambdaUpdate(KnowledgeChunkDO.class)
                                .in(KnowledgeChunkDO::getId, needUpdateIds)
                                .set(KnowledgeChunkDO::getEnabled, 1)
                                .set(KnowledgeChunkDO::getUpdatedBy, UserContext.getUsername())
                );
                vectorStoreService.indexDocumentChunks(collectionName, docId, vectorChunks);
            });
        } else {
            transactionOperations.executeWithoutResult(status -> {
                chunkMapper.update(
                        Wrappers.lambdaUpdate(KnowledgeChunkDO.class)
                                .in(KnowledgeChunkDO::getId, needUpdateIds)
                                .set(KnowledgeChunkDO::getEnabled, 0)
                                .set(KnowledgeChunkDO::getUpdatedBy, UserContext.getUsername())
                );
                vectorStoreService.deleteChunksByIds(collectionName, needUpdateIds);
            });
        }

        log.info("批量{}Chunk 成功, kbId={}, docId={}, count={}", enabled ? "启用" : "禁用",
                documentDO.getKbId(), docId, needUpdateIds.size());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateEnabledByDocId(String docId, String kbId, boolean enabled) {
        int enabledValue = enabled ? 1 : 0;
        chunkMapper.update(
                Wrappers.lambdaUpdate(KnowledgeChunkDO.class)
                        .eq(KnowledgeChunkDO::getDocId, docId)
                        .set(KnowledgeChunkDO::getEnabled, enabledValue)
                        .set(KnowledgeChunkDO::getUpdatedBy, UserContext.getUsername())
        );
        log.info("根据文档ID更新所有Chunk启用状态, kbId={}, docId={}, enabled={}", kbId, docId, enabled);
    }

    @Override
    public List<EmbeddedChunk> embedPersistedChunks(String docId, VectorTarget target) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        Assert.notNull(documentDO, () -> new ClientException("文档不存在"));

        List<KnowledgeChunkDO> chunkDOList = chunkMapper.selectList(
                Wrappers.lambdaQuery(KnowledgeChunkDO.class)
                        .eq(KnowledgeChunkDO::getDocId, docId)
                        .orderByAsc(KnowledgeChunkDO::getChunkIndex)
        );
        if (CollUtil.isEmpty(chunkDOList)) {
            return List.of();
        }
        return embedPersisted(chunkDOList, target);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByDocId(String docId) {
        if (docId == null) {
            return;
        }
        chunkMapper.delete(new LambdaQueryWrapper<KnowledgeChunkDO>().eq(KnowledgeChunkDO::getDocId, docId));
    }

    // ==================== 私有方法 ====================

    /**
     * 启用 chunk 前必须保证所属文档为启用状态
     */
    private void validateDocumentEnabledForChunkEnable(KnowledgeDocumentDO documentDO, boolean enableChunk) {
        if (!enableChunk) {
            return;
        }
        if (!Integer.valueOf(1).equals(documentDO.getEnabled())) {
            throw new ClientException("文档未启用，无法启用Chunk，请先启用文档");
        }
    }

    /**
     * 将单个 chunk 同步到向量库
     */
    private void syncChunkToVector(String collectionName, String docId, KnowledgeChunkDO chunkDO,
                                   VectorTarget target) {
        EmbeddedChunk chunk = embedPersisted(List.of(chunkDO), target).get(0);
        vectorStoreService.indexDocumentChunks(collectionName, docId, List.of(chunk));

        log.debug("同步 Chunk 到向量库成功, collectionName={}, docId={}, chunkId={}", collectionName, docId, chunkDO.getId());
    }

    /**
     * 从向量库删除单个 chunk
     */
    private void deleteChunkFromVector(String collectionName, String chunkId) {
        vectorStoreService.deleteChunkById(collectionName, chunkId);
        log.debug("从向量库删除 Chunk, collectionName={}, chunkId={}", collectionName, chunkId);
    }

    /**
     * 已入库块重新向量化：向量文本取库里那一份，块 ID 沿用关系库主键
     * <p>
     * 全系统"行 → 向量"的唯一入口，见 {@link ChunkAssembler#restore}
     */
    private List<EmbeddedChunk> embedPersisted(List<KnowledgeChunkDO> rows, VectorTarget target) {
        List<Chunk> chunks = rows.stream()
                .map(each -> ChunkAssembler.restore(each.getId(),
                        each.getChunkIndex() == null ? 0 : each.getChunkIndex(),
                        each.getContent(), each.getEmbeddingText()))
                .toList();
        return chunkEmbeddingService.embed(chunks, target);
    }

    private Integer resolveTokenCount(String content) {
        if (!StringUtils.hasText(content)) {
            return 0;
        }
        return tokenCounterService.countTokens(content);
    }
}
```

### 4-14. `knowledge/controller/KnowledgeChunkController.java`

```java
package org.example.testrag.knowledge.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkBatchRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkCreateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkPageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkUpdateRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeChunkVO;
import org.example.testrag.knowledge.service.KnowledgeChunkService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库 Chunk 管理接口
 */
@RestController
@RequiredArgsConstructor
@Validated
public class KnowledgeChunkController {

    private final KnowledgeChunkService knowledgeChunkService;

    /**
     * 分页查询 Chunk 列表
     */
    @GetMapping("/knowledge-base/docs/{doc-id}/chunks")
    public Result<IPage<KnowledgeChunkVO>> pageQuery(@PathVariable("doc-id") String docId,
                                                     @Validated KnowledgeChunkPageRequest requestParam) {
        return Results.success(knowledgeChunkService.pageQuery(docId, requestParam));
    }

    /**
     * 新增 Chunk
     */
    @PostMapping("/knowledge-base/docs/{doc-id}/chunks")
    public Result<KnowledgeChunkVO> create(@PathVariable("doc-id") String docId,
                                           @RequestBody KnowledgeChunkCreateRequest request) {
        return Results.success(knowledgeChunkService.create(docId, request));
    }

    /**
     * 更新 Chunk 内容
     */
    @PutMapping("/knowledge-base/docs/{doc-id}/chunks/{chunk-id}")
    public Result<Void> update(@PathVariable("doc-id") String docId,
                               @PathVariable("chunk-id") String chunkId,
                               @RequestBody KnowledgeChunkUpdateRequest request) {
        knowledgeChunkService.update(docId, chunkId, request);
        return Results.success();
    }

    /**
     * 删除 Chunk
     */
    @DeleteMapping("/knowledge-base/docs/{doc-id}/chunks/{chunk-id}")
    public Result<Void> delete(@PathVariable("doc-id") String docId,
                               @PathVariable("chunk-id") String chunkId) {
        knowledgeChunkService.delete(docId, chunkId);
        return Results.success();
    }

    /**
     * 启用或禁用单条 Chunk
     */
    @PatchMapping("/knowledge-base/docs/{doc-id}/chunks/{chunk-id}/enable")
    public Result<Void> enable(@PathVariable("doc-id") String docId,
                               @PathVariable("chunk-id") String chunkId,
                               @RequestParam("value") boolean enabled) {
        knowledgeChunkService.enableChunk(docId, chunkId, enabled);
        return Results.success();
    }

    /**
     * 批量启用或禁用 Chunk
     */
    @PatchMapping("/knowledge-base/docs/{doc-id}/chunks/batch-enable")
    public Result<Void> batchEnable(@PathVariable("doc-id") String docId,
                                    @RequestParam("value") boolean enabled,
                                    @RequestBody(required = false) KnowledgeChunkBatchRequest request) {
        knowledgeChunkService.batchToggleEnabled(docId, request, enabled);
        return Results.success();
    }
}
```

---

## §5 配置依赖

- **无需改 `pom.xml` / `application.yml`**：hutool（`SecureUtil`/`BeanUtil`/`CollUtil`/`Assert`）、MyBatis-Plus 3.5.14（`selectByIds` 自 3.5.7 起可用）、Spring `TransactionOperations` 均已可用；`rag.default.dimension=1536` 已配置。
- **需手动执行 DDL**：`resources/db/t_knowledge_chunk.sql`（PG `127.0.0.1:5433/testrag`）。
- 依赖的既有组件（**不改动**）：`core.chunk.model.{Chunk,ChunkAssembler,EmbeddedChunk}`、`core.ingest.VectorTarget`、`core.ingest.embed.ChunkEmbeddingService`、`rag.core.vector.VectorStoreService`（实现 `PgVectorStoreService`）、`rag.infra.embedding.EmbeddingService`、`config.RagDefaultProperties`、`common.context.UserContext`。
- **运行前置**：pgvector 表 `t_knowledge_vector` 已建（6.3 已交付）；嵌入 API 可访问（SiliconFlow）。

---

## §6 验收

1. **编译**：
   ```powershell
   cd E:\IdeaProjects\testrag\backend
   .\mvnw.cmd -DskipTests compile
   ```
   四个批次各自编译通过，无未使用 import 警告（尤其 Impl 的 audit 残留）。
2. **建表**：执行 `t_knowledge_chunk.sql`，确认表与两个索引存在。
3. **前置数据**：准备一个 `enabled=1` 且 `status != 'running'` 的文档 `{docId}`，其知识库已配 `embedding_model` + `collection_name`。
4. **冒烟（curl，基地址 `http://localhost:8080`，如需鉴权带上 Sa-Token 头）**：
   ```bash
   # 18 列表
   curl "http://localhost:8080/knowledge-base/docs/{docId}/chunks?current=1&size=10"
   # 19 新增
   curl -X POST "http://localhost:8080/knowledge-base/docs/{docId}/chunks" \
        -H "Content-Type: application/json" -d '{"content":"测试分块内容"}'
   # 20 更新
   curl -X PUT "http://localhost:8080/knowledge-base/docs/{docId}/chunks/{chunkId}" \
        -H "Content-Type: application/json" -d '{"content":"改过的内容"}'
   # 22 单条禁用 / 启用
   curl -X PATCH "http://localhost:8080/knowledge-base/docs/{docId}/chunks/{chunkId}/enable?value=false"
   curl -X PATCH "http://localhost:8080/knowledge-base/docs/{docId}/chunks/{chunkId}/enable?value=true"
   # 23 批量禁用
   curl -X PATCH "http://localhost:8080/knowledge-base/docs/{docId}/chunks/batch-enable?value=false" \
        -H "Content-Type: application/json" -d '{"chunkIds":["{chunkId}"]}'
   # 21 删除
   curl -X DELETE "http://localhost:8080/knowledge-base/docs/{docId}/chunks/{chunkId}"
   ```
5. **断言**：
   - 新增后 `t_knowledge_document.chunk_count` +1；列表可见该 chunk（`content_hash`/`char_count`/`token_count` 有值，`embedding_text == content`）。
   - 更新后 `embedding_text` 随正文变、向量库该 chunkId 记录已更新。
   - 禁用/删除后**向量库中该 chunkId 不存在**；删除后 `chunk_count` -1（不为负）。
   - 批量：请求数 > 500 报错；`chunkIds` 含非本文档 ID 报错；目标状态与现状全同报错。
   - 对 `enabled=0` 的文档执行启用类操作：报“文档未启用”。

---

## §7 完成边界（诚实标注）

- 本阶段**只交付**页面3 的 6 个端点 + 两个补件（`VectorTargetResolver`、`TokenCounterService`）。
- **不接线**：功能12（文档启用/禁用 → 会调用 `updateEnabledByDocId` + `embedPersistedChunks`）、功能13（开始分块 → 6.4 摄取内核）、文档删除级联（会调用 `deleteByDocId`）。上述服务方法**已实现且可编译**，等后续阶段接入调用方即可。
- **不建** `RelationalChunkSink`（摄取侧写 chunk）与 `ChunkMetadataResolver`（检索侧读 chunk），二者分别归 6.4 与检索阶段；届时直接复用本阶段 `t_knowledge_chunk` / `KnowledgeChunkDO` / `KnowledgeChunkMapper`。
- testrag 无前端工程，页面3 前端（`KnowledgeChunksPage.tsx`）不在本阶段范围。
- URL 来源文档尚不能分块（与页面2 一致，URL 拉取未就绪）。
