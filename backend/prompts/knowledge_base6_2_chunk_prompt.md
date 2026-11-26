# 阶段 6.2 Block-Aware 分块层 —— 复刻执行提示词（testrag ← ragent）

> 目标：在 `E:\IdeaProjects\testrag\backend`（单 module，包根 `org.example.testrag`）一比一复刻
> ragent（包根 `com.nageoffer.ai.ragent`）的 `core/chunk` 分块层。
> 蓝本目录：`ragent/bootstrap/src/main/java/com/nageoffer/ai/ragent/core/chunk/`（20 个文件，其中 `ChunkBudget` testrag 已存在，故新建 19 个）。
> 前置：**6.1 解析器框架已落地并编译通过**（本层直接消费 6.1 的 `Block` 模型与 `BlockTextRenderer`）。

---

## 0. 硬约束（沿用项目既有约定，必须逐条遵守）

1. **不简化**：切分判据、打包合并、章节路径、边界回溯、各种守卫与冲突自检 100% 保留，注释中的设计理由一并保留。
2. **永久忽略 `@LogRecord` 与 `bizChangeLogContext`**（本层蓝本本来就没有，不要自行加）。
3. 蓝图文件头部的 Apache License 块**一律删除**，文件直接以 `package` 开头（与 testrag 现有风格一致）。
4. 包名 / 异常映射：
   - `com.nageoffer.ai.ragent.core.chunk.*` → `org.example.testrag.core.chunk.*`
   - `com.nageoffer.ai.ragent.core.parser.*` → `org.example.testrag.core.parser.*`（6.1 已存在，直接 import）
   - `com.nageoffer.ai.ragent.core.chunk.model.ChunkBudget` → **`org.example.testrag.knowledge.ingestion.ChunkBudget`**（见 §2，D4=A）
   - `com.nageoffer.ai.ragent.framework.exception.ServiceException` → `org.example.testrag.common.convention.exception.ServiceException`
5. 外部依赖**无需新增**：`cn.hutool.core.util.IdUtil`（hutool-all 5.8.37 已在 pom）、`org.springframework.util.StringUtils`（spring-core 已在）。**不改 pom、不改 application.yml**。
6. 本层**不接任何 Controller / Service 调用方**：蓝本的调用方 `DefaultIngestionKernel`、`ChunkerNode` 属 6.4（摄取内核），本阶段只交付可独立编译、可独立验证的分块能力。`EmbeddedChunk`（6.3 向量化才使用）按 1:1 一并落地，本阶段无调用方，属预期。

---

## 1. 这一层在做什么（先理解再写代码）

输入 6.1 的 `List<Block>` + 用户预算 `ChunkBudget`（已存在于 `knowledge.ingestion`，由 `IngestionSpec.budget()` 携带），
输出有序的成品块 `List<Chunk>`（index 从 0 单调递增）。固定流水线：

```
ChunkingService.chunk(blocks, budget)
  ├─ budget.isWholeDocument() → 整文档走 BlockTextRenderer 渲染成单块
  └─ 否则 BlockAwareChunkerDispatcher.dispatch：
        逐 Block 遍历：
          HeadingBlock 先经 HeadingHandler 更新章节路径（弹栈规则：弹掉同级与更深层级）
          → 按 Block 类型查注册表选 BlockChunker
          → 各 chunker 产出 List<ChunkDraft>（可能把一个 Block 切成多片，pieces 带 piece 标记）
        → ChunkPacker.pack：以「相邻两个标题之间」为一节，按预算把节打包/合并/节内切分
        → ChunkAssembler.assembleAll：统一分配雪花 chunkId 与序号，
          content 保持文档原貌，embeddingText = 正文未覆盖的章节路径前缀 + 检索正文
```

七条不可违背的切分不变量（代码里已有注释，复刻时不要"优化"掉）：

1. **切不切只看体量不看策略名**：整块 ≤ `toleranceChars()`（默认 maxChars×3，封顶 8192）就不切；超出才降级到 `maxChars` 切，切点必落在结构边界（句末 / 表格行 / 列表项 / 代码行）。
2. **`piece` 标记不可撤销**：一个 Block 被 chunker 切成多片后，打包阶段不得把片并回去（表格行上限、段落 overlap 都会失效）。
3. **切口只落在节边界**，故打包不做块级 overlap；段落的 overlap 只由 `TextSplitter` 负责。
4. **content 是文档原貌**（markdown，标题在正文原位）；**embeddingText 才加章节前缀**，且只补正文未覆盖的那截路径；表格向量文本用 `列名: 值` 而非 markdown 表格；图片向量文本只取描述、不带 URL。
5. 标题 chunker 产出的草稿带 `heading=true` 分节标记，**只记有无不记级别**（级别是解析器主观猜测，位置才客观）。
6. 任何 Block 类型没有 chunker 认领 → `ServiceException`；同一 Block 类型被两个 chunker 认领 → 启动期构造注册表时 `ServiceException`。
7. 不产出碎屑块：小于 `maxChars/4` 的收尾块回并上一块（容忍上限内，哪怕跨节）。

---

## 2. 决策 D4：`ChunkBudget` 保持 `knowledge.ingestion` 原位（A：零改动）

- 蓝本位置：`core.chunk.model.ChunkBudget`；testrag 现状：`org.example.testrag.knowledge.ingestion.ChunkBudget`
  （已核对，与蓝本**逐字一致**，含全部校验常量与工厂方法）。
- 它被同包的 `IngestionSpec` / `IngestionSpecCodec` / `IngestionSpecSchemaProvider` 引用，全无 import 语句；
  且它本质是**用户摄取配置的一部分**（随 IngestionSpec 序列化给前端），留在 ingestion 包语义更顺。
- **本阶段决定：不迁移、不复制、不修改**。新增的 `core.chunk` 类中仅 3 个文件需要
  `import org.example.testrag.knowledge.ingestion.ChunkBudget;`：`ChunkingService`、`blockaware/ChunkContext`、`blockaware/ChunkPacker`。
- 代价（接受）：`core.chunk` 反向依赖 `knowledge.ingestion`，与 6.1 的 ParseProfile 情形一致，全项目分层倒置点统一、可接受。

---

## 3. 文件清单与批次（19 新建；路径相对 `src/main/java/`）

| 批次 | 文件 | 依赖 |
|---|---|---|
| **6.2a 模型（5）** | `core/chunk/model/ChunkMetadata.java`、`ChunkDraft.java`、`Chunk.java`、`EmbeddedChunk.java`、`ChunkAssembler.java` | 6.1 的 `AssetRef`/`Provenance`；hutool |
| **6.2b 文本切分（1）** | `core/chunk/text/TextSplitter.java` | 无（纯静态工具） |
| **6.2c Block 分治（12）** | `core/chunk/blockaware/BlockChunker.java`、`ChunkContext.java`、`HeadingHandler.java`、`HeadingChunker.java`、`ParagraphChunker.java`、`CodeChunker.java`、`ListChunker.java`、`ImageChunker.java`、`TableChunker.java`、`HtmlTableChunker.java`、`ChunkPacker.java`、`BlockAwareChunkerDispatcher.java` | 6.2a + 6.2b + 6.1 Block 七实现 |
| **6.2d 入口（1）** | `core/chunk/ChunkingService.java` | 6.2c + 6.1 `BlockTextRenderer` |

每批完成后执行一次编译：`.\mvnw.cmd -DskipTests compile`（PowerShell，在 `backend` 目录）。
四批全部为 Spring 组件：7 个 chunker / `ChunkPacker` / `HeadingHandler` / `BlockAwareChunkerDispatcher` 是 `@Component`，
`ChunkingService` 是 `@Service`；调度器靠构造器注入 `List<BlockChunker<?>>` 自动收齐，**无需写任何 @Configuration**。

---

## 4. 完整源码（按批次复制；已删 License 头、已换包名与异常）

### 6.2a-1 `core/chunk/model/ChunkMetadata.java`

```java
package org.example.testrag.core.chunk.model;

import org.example.testrag.core.parser.model.AssetRef;
import org.example.testrag.core.parser.model.Provenance;
import lombok.Builder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 块的结构化元数据
 * <p>
 * {@link #toMap()} 是全系统唯一的元数据序列化点，关系库、向量库、关键词索引、图库全部调它，新增字段只改这一处；
 * 键名统一 snake_case，与向量库 metadata 及 ES 索引字段一致，文档级键（{@code doc_id} / {@code chunk_index}）
 * 不是块的内在属性，由各 sink 自己补
 *
 * @param outlinePath 章节层级路径，Excel 的 sheet 名亦走这里
 * @param provenance  原始来源（文件、sheet）
 * @param extras      开放扩展位：块级加工产出（摘要、关键词）与调用方注入的文档级元数据
 */
@Builder
public record ChunkMetadata(
        List<String> outlinePath,
        List<AssetRef> assets,
        Provenance provenance,
        Map<String, Object> extras
) {

    public static final String KEY_ASSETS = "assets";
    public static final String KEY_SOURCE_FILE = "source_file";
    public static final String KEY_SHEET_NAME = "sheet_name";

    public ChunkMetadata {
        outlinePath = immutableCopy(outlinePath);
        assets = immutableCopy(assets);
        extras = extras == null || extras.isEmpty() ? Map.of() : Map.copyOf(extras);
    }

    /**
     * 空元数据：仅用于测试与确实没有任何结构信息的场景
     */
    public static ChunkMetadata empty() {
        return new ChunkMetadata(List.of(), List.of(), null, Map.of());
    }

    /**
     * 合并扩展位并返回新对象：块级加工（摘要 / 关键词）与文档级元数据注入用
     */
    public ChunkMetadata withExtras(Map<String, Object> additional) {
        if (additional == null || additional.isEmpty()) {
            return this;
        }
        Map<String, Object> merged = new LinkedHashMap<>(extras);
        merged.putAll(additional);
        return new ChunkMetadata(outlinePath, assets, provenance, merged);
    }

    /**
     * 序列化为各索引后端通用的扁平 Map：空值一律不写入，向量库 JSONB 与 ES 文档都按需读键
     */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        // 扩展位先写，结构化键后写：结构化事实是权威，加工产物不得覆盖它
        map.putAll(extras);
        if (!assets.isEmpty()) {
            List<Map<String, Object>> assetMaps = new ArrayList<>(assets.size());
            for (AssetRef asset : assets) {
                Map<String, Object> one = new LinkedHashMap<>();
                putIfPresent(one, "url", asset.publicUrl());
                putIfPresent(one, "mime", asset.mime());
                assetMaps.add(one);
            }
            map.put(KEY_ASSETS, assetMaps);
        }
        if (provenance != null) {
            putIfPresent(map, KEY_SOURCE_FILE, provenance.sourceFile());
            putIfPresent(map, KEY_SHEET_NAME, provenance.sheetName());
        }
        return map;
    }

    private static void putIfPresent(Map<String, Object> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }

    private static <T> List<T> immutableCopy(List<T> source) {
        return source == null || source.isEmpty() ? List.of() : List.copyOf(source);
    }
}
```

### 6.2a-2 `core/chunk/model/ChunkDraft.java`

```java
package org.example.testrag.core.chunk.model;

import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 块草稿：切分与合并阶段的中间形态，尚未分配 ID、尚未组装向量文本
 * <p>
 * 合并必须发生在装配之前：向量文本带章节路径前缀，合并两个成品块会把前缀重复若干遍；序号与块 ID 同样留到装配时统一分配
 *
 * @param content       展示原貌
 * @param embeddingBody 检索正文，为空时装配阶段回落到 {@code content}
 * @param piece         是否为单个 Block 被切开的其中一片，详见 {@link #pieces}
 * @param heading       是否含标题，详见 {@link #ofHeading}
 */
public record ChunkDraft(String content, String embeddingBody, ChunkMetadata metadata,
                         boolean piece, boolean heading) {

    public ChunkDraft {
        content = content == null ? "" : content;
        metadata = metadata == null ? ChunkMetadata.empty() : metadata;
    }

    public static ChunkDraft of(String content, ChunkMetadata metadata) {
        return new ChunkDraft(content, null, metadata, false, false);
    }

    public static ChunkDraft of(String content, String embeddingBody, ChunkMetadata metadata) {
        return new ChunkDraft(content, embeddingBody, metadata, false, false);
    }

    /**
     * 标题草稿：打包阶段的分节标记，一个标题起一节
     * <p>
     * 只记有无不记级别：级别由解析器主观判定，MinerU 按字号猜，同一份文档 markdown 三级到了 PDF 全成二级，
     * 任何比较级别的判据都会给出两种切法；位置则是客观的
     */
    public static ChunkDraft ofHeading(String content, String embeddingBody, ChunkMetadata metadata) {
        return new ChunkDraft(content, embeddingBody, metadata, false, true);
    }

    /**
     * 标记一个 Block 的切分产物：只有一片说明没切开，原样返回
     * <p>
     * 一个 Block 该怎么分，切它的 chunker 才是权威，合并阶段不得撤销：表格按行数上限切出的片被并回去，
     * 上限就形同虚设；段落切出的片各自带着重叠文本，并回去等于把那段重叠在同一块里复制一遍
     */
    public static List<ChunkDraft> pieces(List<ChunkDraft> drafts) {
        if (drafts.size() <= 1) {
            return drafts;
        }
        List<ChunkDraft> marked = new ArrayList<>(drafts.size());
        for (ChunkDraft draft : drafts) {
            marked.add(new ChunkDraft(draft.content(), draft.embeddingBody(), draft.metadata(),
                    true, draft.heading()));
        }
        return marked;
    }

    /**
     * 检索正文：未显式提供时回落到展示原貌
     */
    public String effectiveBody() {
        return StringUtils.hasText(embeddingBody) ? embeddingBody : content;
    }

    /**
     * 是否显式指定了检索正文：合并时据此区分，否则图片块那份去掉 URL 噪声的检索正文会退化成带 URL 的展示文本
     */
    public boolean hasExplicitBody() {
        return StringUtils.hasText(embeddingBody);
    }
}
```

### 6.2a-3 `core/chunk/model/Chunk.java`

```java
package org.example.testrag.core.chunk.model;

/**
 * 分块产物：不可变，不含向量
 * <p>
 * 构造期强制 {@code embeddingText} 非空，忘记注入章节上下文就构造不出对象
 *
 * @param index         块在文档中的序号，从 0 开始
 * @param content       文档原貌（markdown，标题按原文位置在正文内），回填 LLM 上下文与前端预览用
 * @param embeddingText 向量文本（章节路径 + 正文），不参与展示
 */
public record Chunk(
        String chunkId,
        int index,
        String content,
        String embeddingText,
        ChunkMetadata metadata
) {

    public Chunk {
        if (chunkId == null || chunkId.isBlank()) {
            throw new IllegalArgumentException("chunkId 不能为空");
        }
        if (index < 0) {
            throw new IllegalArgumentException("index 必须 >= 0，实际 " + index);
        }
        if (content == null) {
            throw new IllegalArgumentException("content 不能为 null，chunkId=" + chunkId);
        }
        if (embeddingText == null || embeddingText.isBlank()) {
            throw new IllegalArgumentException("embeddingText 不能为空，chunkId=" + chunkId
                    + "——向量文本由 chunker 基类统一组装章节上下文");
        }
        metadata = metadata == null ? ChunkMetadata.empty() : metadata;
    }

    /**
     * 复制并替换元数据：块级加工（摘要 / 关键词）写扩展位用，向量文本不受影响，向量在此之前已算完
     */
    public Chunk withMetadata(ChunkMetadata newMetadata) {
        return new Chunk(chunkId, index, content, embeddingText, newMetadata);
    }
}
```

### 6.2a-4 `core/chunk/model/EmbeddedChunk.java`

```java
package org.example.testrag.core.chunk.model;

/**
 * 已向量化的块：索引层的唯一入参（6.3 向量化落地后才有调用方，本阶段按 1:1 一并交付）
 * <p>
 * 与 {@link Chunk} 分开是为了让未向量化的块在类型上就进不了索引层；record 的 equals / hashCode 对数组按引用比较，
 * 此类型仅作数据传输，不应放进 Set 或作为 Map 键
 *
 * @param embedding 向量，维度由部署级配置固定，写入前已在向量化阶段校验
 */
public record EmbeddedChunk(Chunk chunk, float[] embedding) {

    public EmbeddedChunk {
        if (chunk == null) {
            throw new IllegalArgumentException("chunk 不能为 null");
        }
        if (embedding == null || embedding.length == 0) {
            throw new IllegalArgumentException("embedding 不能为空，chunkId=" + chunk.chunkId());
        }
    }

    public String chunkId() {
        return chunk.chunkId();
    }

    public int index() {
        return chunk.index();
    }

    public String content() {
        return chunk.content();
    }

    public String embeddingText() {
        return chunk.embeddingText();
    }

    public ChunkMetadata metadata() {
        return chunk.metadata();
    }

    public int dimension() {
        return embedding.length;
    }
}
```

### 6.2a-5 `core/chunk/model/ChunkAssembler.java`

```java
package org.example.testrag.core.chunk.model;

import cn.hutool.core.util.IdUtil;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 块装配器：草稿 → 成品块的唯一通道
 * <p>
 * 展示文本原样落地，章节上下文只补进向量文本：{@code content} 是文档原貌，标题按原文位置已在正文里，
 * 再拼一份合成前缀等于篡改原文
 */
public final class ChunkAssembler {

    private static final String CONTEXT_SEPARATOR = "\n";

    private static final String OUTLINE_SEPARATOR = " / ";

    private ChunkAssembler() {
    }

    /**
     * 批量装配：草稿须已完成切分与合并，序号按列表顺序从 0 起分配
     */
    public static List<Chunk> assembleAll(List<ChunkDraft> drafts) {
        if (drafts == null || drafts.isEmpty()) {
            return List.of();
        }
        List<Chunk> chunks = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            chunks.add(assemble(i, drafts.get(i)));
        }
        return chunks;
    }

    /**
     * 单块装配：分配新的块 ID
     */
    public static Chunk assemble(int index, ChunkDraft draft) {
        return assemble(nextChunkId(), index, draft);
    }

    /**
     * 用既有块 ID 装配：人工编辑单块后重新入库时用，换一个 ID 会让关系库与向量库的主键对不上
     */
    public static Chunk assemble(String chunkId, int index, ChunkDraft draft) {
        ChunkMetadata metadata = draft.metadata();
        return new Chunk(chunkId, index, draft.content(),
                composeEmbeddingText(metadata, draft.effectiveBody(), draft.content()), metadata);
    }

    /**
     * 复原已入库的块：重建向量的唯一正确入口，向量文本取库里那一份而不重新组装
     * <p>
     * 入库时的结构信息（章节路径、表格的 {@code 列名: 值} 渲染、图片去 URL 后的描述）只存在于 {@code embedding_text} 一列，
     * 关系库那边只剩展示文本，重走一遍装配拿到的是裸正文；该列为空时回落展示文本，人工建的块向量文本本就等于正文
     */
    public static Chunk restore(String chunkId, int index, String content, String embeddingText) {
        return new Chunk(chunkId, index, content,
                StringUtils.hasText(embeddingText) ? embeddingText : content, ChunkMetadata.empty());
    }

    /**
     * 块 ID 生成：全系统单点
     */
    public static String nextChunkId() {
        return IdUtil.getSnowflakeNextIdStr();
    }

    /**
     * 向量文本：章节路径中正文尚未覆盖的那一段 + 正文
     * <p>
     * 同一节被切成多块时只有首块的正文自带标题，路径前缀是续块唯一的章节词面来源；首块把自带的那几级
     * 再拼一遍只是把章节名连写两次，白占向量里的位置
     */
    private static String composeEmbeddingText(ChunkMetadata metadata, String body, String content) {
        StringBuilder sb = new StringBuilder();
        appendIfPresent(sb, missingOutlinePrefix(metadata, content));
        appendIfPresent(sb, body);
        return sb.toString();
    }

    /**
     * 取正文尚未覆盖的那截章节路径：路径自根向下，块自带的标题必然是它的一个后缀，故截到首个命中即可
     * <p>
     * 从 {@code ### 1.3} 起头的块自带末级标题却不带章级，整条省掉会把章级上下文一并丢掉，
     * 所以按级判断而不是「含标题就不拼」
     */
    private static String missingOutlinePrefix(ChunkMetadata metadata, String content) {
        List<String> path = metadata.outlinePath();
        int keep = 0;
        while (keep < path.size() && !content.contains(path.get(keep))) {
            keep++;
        }
        return keep == 0 ? null : String.join(OUTLINE_SEPARATOR, path.subList(0, keep));
    }

    private static void appendIfPresent(StringBuilder sb, String part) {
        if (!StringUtils.hasText(part)) {
            return;
        }
        if (!sb.isEmpty()) {
            sb.append(CONTEXT_SEPARATOR);
        }
        sb.append(part.strip());
    }
}
```

> **6.2a 编译门**：`.\mvnw.cmd -DskipTests compile` 通过后再进 6.2b。

### 6.2b-1 `core/chunk/text/TextSplitter.java`

```java
package org.example.testrag.core.chunk.text;

import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 边界感知的文本切分：按预算切开长文本，切点落在自然边界而非下标处
 * <p>
 * 边界回溯顺序为换行 → 中文句末标点 → 英文句末标点，另做 URL 断行修复与 CJK 软换行合并，
 * 换用裸 {@code substring} 会把句子、URL、数字腰斩
 */
public final class TextSplitter {

    private TextSplitter() {
    }

    /**
     * 切分文本，空文本返回空列表
     *
     * @param overlapChars 相邻片重叠字符数，同时作为边界回溯的最大距离
     */
    public static List<String> split(String text, int maxChars, int overlapChars) {
        if (!StringUtils.hasText(text)) {
            return List.of();
        }
        String normalized = normalize(text);
        if (normalized.length() <= maxChars) {
            return List.of(normalized);
        }

        int chunkSize = Math.max(1, maxChars);
        int overlap = chunkSize > 1 ? Math.min(Math.max(0, overlapChars), chunkSize - 1) : 0;
        int len = normalized.length();

        List<String> pieces = new ArrayList<>();
        int start = 0;
        int lastEnd = -1;
        while (start < len) {
            int targetEnd = Math.min(start + chunkSize, len);
            int end = adjustToBoundary(normalized, start, targetEnd, overlap);
            // 强制推进：回退过头会导致片段重复甚至停滞
            if (end <= start || end <= lastEnd) {
                end = targetEnd;
            }
            String piece = normalized.substring(start, end);
            if (StringUtils.hasText(piece.strip())) {
                pieces.add(piece);
            }
            lastEnd = end;
            if (end >= len) {
                break;
            }
            int nextStart = Math.max(0, end - overlap);
            if (nextStart <= start) {
                nextStart = end;
            }
            start = nextStart;
        }
        return pieces;
    }

    /**
     * 边界回溯：优先换行，其次中文句末标点，最后英文句末标点
     * <p>
     * 英文点号必须后接空白或结尾才算边界，否则会把 URL 的域名点切开；回溯距离不超过 overlap，避免相邻片高度重复
     */
    private static int adjustToBoundary(String text, int start, int targetEnd, int overlap) {
        if (targetEnd <= start) {
            return targetEnd;
        }
        int maxLookback = Math.min(overlap, targetEnd - start);
        if (maxLookback <= 0) {
            return targetEnd;
        }

        for (int i = 0; i <= maxLookback; i++) {
            int pos = targetEnd - i - 1;
            if (pos <= start) {
                break;
            }
            if (text.charAt(pos) == '\n') {
                return pos + 1;
            }
        }
        for (int i = 0; i <= maxLookback; i++) {
            int pos = targetEnd - i - 1;
            if (pos <= start) {
                break;
            }
            char c = text.charAt(pos);
            if (c == '。' || c == '！' || c == '？') {
                return pos + 1;
            }
        }
        for (int i = 0; i <= maxLookback; i++) {
            int pos = targetEnd - i - 1;
            if (pos <= start) {
                break;
            }
            char c = text.charAt(pos);
            if (c == '.' || c == '!' || c == '?') {
                int next = pos + 1;
                if (next >= text.length() || Character.isWhitespace(text.charAt(next))) {
                    return next;
                }
            }
        }
        return targetEnd;
    }

    /**
     * 归一化：去 {@code \r}、修复被换行拆开的 URL、合并中文词中间的软换行
     * <p>
     * 两处绝不合并：跨空行（空行是段落分隔，合并会把图片链接与其后的标题粘连）、下一行像列表项开头（{@code 2.} / {@code 10)}）
     */
    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String src = text.replace("\r", "");
        StringBuilder out = new StringBuilder(src.length());
        boolean inUrl = false;

        for (int i = 0; i < src.length(); i++) {
            if (!inUrl && looksLikeUrlStart(src, i)) {
                inUrl = true;
            }
            char c = src.charAt(i);

            if (inUrl) {
                if (Character.isWhitespace(c)) {
                    int j = i;
                    int newlineCount = 0;
                    while (j < src.length() && Character.isWhitespace(src.charAt(j))) {
                        if (src.charAt(j) == '\n') {
                            newlineCount++;
                        }
                        j++;
                    }
                    boolean sawNewline = newlineCount > 0;
                    boolean blankLine = newlineCount >= 2;
                    char prev = i > 0 ? src.charAt(i - 1) : 0;
                    char next = j < src.length() ? src.charAt(j) : 0;

                    if (sawNewline && !blankLine && next != 0 && shouldJoinBrokenUrl(prev, next, src, j)) {
                        i = j - 1;
                        continue;
                    }
                    out.append(src, i, j);
                    inUrl = false;
                    i = j - 1;
                    continue;
                }
                out.append(c);
                if (!isUrlChar(c) && !isCommonUrlPunct(c)) {
                    inUrl = false;
                }
                continue;
            }

            if (c == '\n') {
                char prev = i > 0 ? src.charAt(i - 1) : 0;
                char next = i + 1 < src.length() ? src.charAt(i + 1) : 0;
                // 中文词被软换行拆开：商\n保通 → 商保通
                if (isCjkWordChar(prev) && isCjkWordChar(next)) {
                    continue;
                }
                out.append('\n');
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean shouldJoinBrokenUrl(char prev, char next, String s, int nextIndex) {
        if (isListItemStart(s, nextIndex)) {
            return false;
        }
        if (prev == '.' && Character.isLetter(next)) {
            return true;
        }
        if (prev == '/' || prev == '?' || prev == '&' || prev == '='
                || prev == '#' || prev == '%' || prev == '-' || prev == '_' || prev == ':') {
            return true;
        }
        return next == '/' || next == '?' || next == '&' || next == '=' || next == '#';
    }

    private static boolean isListItemStart(String s, int i) {
        int p = i;
        while (p < s.length() && (s.charAt(p) == ' ' || s.charAt(p) == '\t')) {
            p++;
        }
        int start = p;
        while (p < s.length() && Character.isDigit(s.charAt(p))) {
            p++;
        }
        if (p == start) {
            return false;
        }
        return p < s.length() && (s.charAt(p) == '.' || s.charAt(p) == '）' || s.charAt(p) == ')');
    }

    private static boolean looksLikeUrlStart(String s, int i) {
        return s.startsWith("http://", i) || s.startsWith("https://", i);
    }

    private static boolean isUrlChar(char c) {
        if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9') {
            return true;
        }
        return c == '-' || c == '.' || c == '_' || c == '~'
                || c == ':' || c == '/' || c == '?' || c == '#'
                || c == '[' || c == ']' || c == '@'
                || c == '!' || c == '$' || c == '&' || c == '\''
                || c == '(' || c == ')' || c == '*' || c == '+'
                || c == ',' || c == ';' || c == '=' || c == '%';
    }

    private static boolean isCommonUrlPunct(char c) {
        return c == '.' || c == '/' || c == '?' || c == '&' || c == '=' || c == '-' || c == '_' || c == '%';
    }

    private static boolean isCjkWordChar(char c) {
        if (c == 0 || Character.isWhitespace(c)) {
            return false;
        }
        return isCjkOrFullWidthLetterOrDigit(c) && !isCjkPunctuation(c);
    }

    private static boolean isCjkOrFullWidthLetterOrDigit(char c) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS;
    }

    private static boolean isCjkPunctuation(char c) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || block == Character.UnicodeBlock.GENERAL_PUNCTUATION
                || c == '。' || c == '，' || c == '、' || c == '；' || c == '：'
                || c == '！' || c == '？' || c == '（' || c == '）' || c == '【' || c == '】'
                || c == '《' || c == '》' || c == '“' || c == '”' || c == '‘' || c == '’';
    }
}
```

### 6.2c-1 `core/chunk/blockaware/BlockChunker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.parser.model.Block;

import java.util.List;

/**
 * Block 类型专属的切分器：每个实现自报处理哪个 Block 类型、怎么切
 * <p>
 * 前者让调度器靠查表工作，新增 Block 类型只补一个实现即可；能否与邻居并块不由 Block 类型决定，
 * 由 {@link ChunkPacker} 按预算算出来
 *
 * @param <B> 该 chunker 处理的 Block 子类型
 */
public interface BlockChunker<B extends Block> {

    /**
     * 注册键：本 chunker 处理的 Block 类型
     */
    Class<B> blockType();

    /**
     * 把单个 Block 切分为若干草稿，可能为空；序号与块 ID 由装配阶段统一分配
     * <p>
     * 切与不切的判据全类型统一：整块撑得住 {@link org.example.testrag.knowledge.ingestion.ChunkBudget#toleranceChars()}
     * 就不切，超出才按块大小降级切分，且切点一律落在结构边界（行、表格行、列表项、句末）上
     */
    List<ChunkDraft> chunk(B block, ChunkContext ctx);
}
```

### 6.2c-2 `core/chunk/blockaware/ChunkContext.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.knowledge.ingestion.ChunkBudget;

import java.util.List;

/**
 * 切分上下文：调度器遍历 Block 列表时构造并传给每个 chunker，章节路径由 {@link HeadingHandler} 累积
 */
public record ChunkContext(List<String> outlinePath, ChunkBudget budget) {

    public ChunkContext {
        outlinePath = outlinePath == null ? List.of() : List.copyOf(outlinePath);
    }

    public static ChunkContext of(List<String> outlinePath, ChunkBudget budget) {
        return new ChunkContext(outlinePath, budget);
    }
}
```

### 6.2c-3 `core/chunk/blockaware/HeadingHandler.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.parser.model.HeadingBlock;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 标题处理器：按原始 heading 级别弹栈，维护调度器持有的章节路径
 * <p>
 * 无状态，摄取并发共用同一实例，路径由调用方持有并逐块传入
 */
@Component
public class HeadingHandler {

    /**
     * 章节路径连同各级的原始 heading 级别
     * <p>
     * 级别必须一起留着：只看路径深度无法判断新标题该挂在哪一级下，不以 H1 开头的文档会把同级章节层层嵌套
     */
    public record Outline(List<String> path, List<Integer> levels) {

        public static final Outline EMPTY = new Outline(List.of(), List.of());

        public Outline {
            path = path == null ? List.of() : List.copyOf(path);
            levels = levels == null ? List.of() : List.copyOf(levels);
        }
    }

    /**
     * 根据 heading 更新章节路径，入参与返回值都不可变
     */
    public Outline update(Outline current, HeadingBlock heading) {
        Outline base = current == null ? Outline.EMPTY : current;
        if (heading == null) {
            return base;
        }
        int level = Math.max(1, heading.level());

        // 弹掉同级与更深的祖先，真正的父级是最近一个级别更小的标题
        int keep = base.levels().size();
        while (keep > 0 && base.levels().get(keep - 1) >= level) {
            keep--;
        }

        List<String> path = new ArrayList<>(base.path().subList(0, keep));
        List<Integer> levels = new ArrayList<>(base.levels().subList(0, keep));
        path.add(heading.text() == null ? "" : heading.text());
        levels.add(level);
        return new Outline(path, levels);
    }
}
```

### 6.2c-4 `core/chunk/blockaware/HeadingChunker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.parser.model.HeadingBlock;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 标题 chunker：标题按原文位置回到正文
 * <p>
 * 标题不产块的话，{@code content} 就不是文档原貌而是被剥掉全部结构的裸正文，命中的块回填模型时也无从
 * 判断出自哪一节；井号数取原始级别，不按路径深度重算
 */
@Component
public class HeadingChunker implements BlockChunker<HeadingBlock> {

    private static final int MAX_LEVEL = 6;

    @Override
    public Class<HeadingBlock> blockType() {
        return HeadingBlock.class;
    }

    @Override
    public List<ChunkDraft> chunk(HeadingBlock block, ChunkContext ctx) {
        if (block == null || !StringUtils.hasText(block.text())) {
            return List.of();
        }
        String text = block.text().strip();
        ChunkMetadata metadata = ChunkMetadata.builder()
                .outlinePath(ctx.outlinePath())
                .provenance(block.provenance())
                .build();

        int level = Math.min(MAX_LEVEL, Math.max(1, block.level()));
        // 向量文本不带井号，markdown 标记对嵌入模型是零信息 token
        return List.of(ChunkDraft.ofHeading("#".repeat(level) + " " + text, text, metadata));
    }
}
```

### 6.2c-5 `core/chunk/blockaware/ParagraphChunker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.chunk.text.TextSplitter;
import org.example.testrag.core.parser.model.ParagraphBlock;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 段落 chunker：优先整段保留，超出容忍上限才按块大小降级切分
 * <p>
 * 切分一律委托 {@link TextSplitter}，由它做边界回溯（换行 / 中文句末 / 英文句末）与文本归一化
 * （URL 断行修复、CJK 软换行合并），本类不自行按下标截断
 */
@Component
public class ParagraphChunker implements BlockChunker<ParagraphBlock> {

    @Override
    public Class<ParagraphBlock> blockType() {
        return ParagraphBlock.class;
    }

    @Override
    public List<ChunkDraft> chunk(ParagraphBlock block, ChunkContext ctx) {
        if (block == null) {
            return List.of();
        }
        int overlap = ctx.budget().overlapChars();
        // 先按容忍上限量一次，切不动说明整段撑得住；量出多片才退回块大小重切
        List<String> pieces = TextSplitter.split(block.text(), ctx.budget().toleranceChars(), overlap);
        if (pieces.size() > 1) {
            pieces = TextSplitter.split(block.text(), ctx.budget().maxChars(), overlap);
        }
        if (pieces.isEmpty()) {
            return List.of();
        }

        ChunkMetadata metadata = ChunkMetadata.builder()
                .outlinePath(ctx.outlinePath())
                .provenance(block.provenance())
                .build();

        List<ChunkDraft> result = new ArrayList<>(pieces.size());
        for (String piece : pieces) {
            result.add(ChunkDraft.of(piece, metadata));
        }
        return ChunkDraft.pieces(result);
    }
}
```

### 6.2c-6 `core/chunk/blockaware/CodeChunker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.parser.model.CodeBlock;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 代码块 chunker：优先整块保留，超出容忍上限才按行边界降级切分，每块重复围栏
 * <p>
 * 半截行与缺失围栏会破坏渲染与理解，所以默认不切；但 txt 的缩进段落会被解析成代码块、
 * 真代码文件本身也可能远超预算，单块顶穿嵌入模型输入上限会被静默截断、尾部等于没入库
 */
@Component
public class CodeChunker implements BlockChunker<CodeBlock> {

    @Override
    public Class<CodeBlock> blockType() {
        return CodeBlock.class;
    }

    @Override
    public List<ChunkDraft> chunk(CodeBlock block, ChunkContext ctx) {
        if (block == null) {
            return List.of();
        }
        String language = block.language() == null ? "" : block.language();
        String code = block.code() == null ? "" : block.code();

        ChunkMetadata metadata = ChunkMetadata.builder()
                .outlinePath(ctx.outlinePath())
                .provenance(block.provenance())
                .build();

        List<String> segments = code.length() <= ctx.budget().toleranceChars()
                ? List.of(code)
                : splitByLines(code, ctx.budget().maxChars());

        List<ChunkDraft> result = new ArrayList<>(segments.size());
        for (String segment : segments) {
            String markdown = "```" + language + "\n" + segment + "\n```";
            result.add(ChunkDraft.of(markdown, segment, metadata));
        }
        return ChunkDraft.pieces(result);
    }

    /**
     * 按行累加切分：单行超预算时整行独立成块，绝不从行中间切断
     */
    private static List<String> splitByLines(String code, int maxChars) {
        List<String> segments = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : code.split("\n", -1)) {
            int addition = current.isEmpty() ? line.length() : current.length() + 1 + line.length();
            if (!current.isEmpty() && addition > maxChars) {
                segments.add(current.toString());
                current.setLength(0);
            }
            if (!current.isEmpty()) {
                current.append('\n');
            }
            current.append(line);
        }
        if (!current.isEmpty()) {
            segments.add(current.toString());
        }
        return segments.isEmpty() ? List.of(code) : segments;
    }
}
```

### 6.2c-7 `core/chunk/blockaware/ListChunker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.parser.model.ListBlock;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 列表 chunker：按渲染后的字符体量把列表项贪心分组，绝不从项中间切断
 * <p>
 * 度量取字符而非项数：项数是体量的坏代理，十几条词条的清单合起来两百来字，按项数切开后打包器又原样并回来，
 * 只在正文里留下一串多余空行
 */
@Component
public class ListChunker implements BlockChunker<ListBlock> {

    @Override
    public Class<ListBlock> blockType() {
        return ListBlock.class;
    }

    @Override
    public List<ChunkDraft> chunk(ListBlock block, ChunkContext ctx) {
        if (block == null || block.items() == null || block.items().isEmpty()) {
            return List.of();
        }
        List<String> items = block.items();
        ChunkMetadata metadata = ChunkMetadata.builder()
                .outlinePath(ctx.outlinePath())
                .provenance(block.provenance())
                .build();

        // 整份清单撑得住容忍上限就不切，切开后「要交哪些材料」这类问题只能召回半份
        int budget = Math.max(1, renderedLength(block) <= ctx.budget().toleranceChars()
                ? ctx.budget().toleranceChars()
                : ctx.budget().maxChars());
        List<ChunkDraft> result = new ArrayList<>();
        int start = 0;
        int cost = 0;
        for (int i = 0; i < items.size(); i++) {
            // 加一算项间换行；单项自身超预算时独立成块，硬切只会把词条腰斩
            int itemCost = renderItem(block, i + 1, items.get(i)).length() + 1;
            if (i > start && cost + itemCost > budget) {
                result.add(buildDraft(items.subList(start, i), start + 1, block, metadata));
                start = i;
                cost = 0;
            }
            cost += itemCost;
        }
        result.add(buildDraft(items.subList(start, items.size()), start + 1, block, metadata));
        return ChunkDraft.pieces(result);
    }

    /**
     * {@code startNumber} 仅对有序列表生效，作为本块的起始编号
     */
    private ChunkDraft buildDraft(List<String> items, int startNumber, ListBlock block,
                                 ChunkMetadata metadata) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append(renderItem(block, startNumber + i, items.get(i)));
        }
        return ChunkDraft.of(sb.toString(), metadata);
    }

    /**
     * 整份清单渲染后的体量，含项间换行，用于判断切不切
     */
    private static int renderedLength(ListBlock block) {
        int total = 0;
        List<String> items = block.items();
        for (int i = 0; i < items.size(); i++) {
            total += renderItem(block, i + 1, items.get(i)).length() + 1;
        }
        return total;
    }

    /**
     * 单项渲染，同时用作预算切分的体量度量
     */
    private static String renderItem(ListBlock block, int number, String item) {
        return block.ordered() ? number + ". " + item : "- " + item;
    }
}
```

### 6.2c-8 `core/chunk/blockaware/ImageChunker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.parser.model.AssetRef;
import org.example.testrag.core.parser.model.ImageBlock;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 图片 chunker：一图一块，展示文本是描述 + markdown 图片链接，向量文本只取描述
 * <p>
 * 图片 URL 进向量是纯噪声，只在无描述时（如 MinerU 抽图）才回落到链接本身；声明为可流动，
 * 让图与它的前导语 / 解释文字同块，检索命中即带图
 */
@Component
public class ImageChunker implements BlockChunker<ImageBlock> {

    @Override
    public Class<ImageBlock> blockType() {
        return ImageBlock.class;
    }

    @Override
    public List<ChunkDraft> chunk(ImageBlock block, ChunkContext ctx) {
        if (block == null || block.asset() == null) {
            return List.of();
        }
        AssetRef asset = block.asset();
        String markdown = "![" + pickCaption(block) + "](" + asset.publicUrl() + ")";

        String description = block.description();
        boolean hasDescription = description != null && !description.isBlank();
        String content = hasDescription ? description.strip() + "\n\n" + markdown : markdown;

        ChunkMetadata metadata = ChunkMetadata.builder()
                .outlinePath(ctx.outlinePath())
                .assets(List.of(asset))
                .provenance(block.provenance())
                .build();

        return List.of(ChunkDraft.of(content, hasDescription ? description.strip() : null, metadata));
    }

    private String pickCaption(ImageBlock block) {
        if (block.caption() != null && !block.caption().isEmpty()) {
            return block.caption();
        }
        if (block.altText() != null && !block.altText().isEmpty()) {
            return block.altText();
        }
        return "";
    }

}
```

### 6.2c-9 `core/chunk/blockaware/TableChunker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.parser.model.TableBlock;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 表格 chunker：按 key-value 渲染长度累加到预算，每块都带完整表头，单行超预算时整行原子成块
 * <p>
 * {@code rowsPerChunk} 只作硬上限，兼顾宽表不超嵌入上限、窄表不过度碎片化；展示文本是完整
 * markdown 表格，向量文本改用 {@code 列名: 值}，因为 markdown 表格靠位置对齐列名与值、嵌入模型
 * 读不懂位置；表头不拼进向量文本，KV 正文已逐格自带列名，重复前缀会把同一张表各块的向量朝同一
 * 方向拉、压缩块间距离，表身份由 sheet 名经章节路径承载
 */
@Component
public class TableChunker implements BlockChunker<TableBlock> {

    @Override
    public Class<TableBlock> blockType() {
        return TableBlock.class;
    }

    @Override
    public List<ChunkDraft> chunk(TableBlock block, ChunkContext ctx) {
        if (block == null) {
            return List.of();
        }
        List<String> headers = block.headers() == null ? List.of() : block.headers();
        List<List<String>> rows = block.rows() == null ? List.of() : block.rows();
        if (headers.isEmpty() && rows.isEmpty()) {
            return List.of();
        }

        // 预算只量 KV 行本身，刻意不扣装配器追加的章节路径前缀：真去扣，深层章节会把可用预算逼近 0，
        // 退化成每行一块、每块大半是逐字相同的前缀
        int maxRows = Math.max(1, ctx.budget().rowsPerChunk());
        // 整张表撑得住容忍上限就不切，切开后每块虽重带表头，跨块的行间对比仍然做不了
        int budget = rows.size() <= maxRows
                && renderKeyValueRows(headers, rows).length() <= ctx.budget().toleranceChars()
                ? ctx.budget().toleranceChars()
                : Math.max(1, ctx.budget().maxChars());

        List<ChunkDraft> result = new ArrayList<>();

        if (rows.isEmpty()) {
            result.add(buildDraft(block, ctx, headers, List.of()));
            return result;
        }

        // 贪心累加：超硬上限或（非空且加入下一行会超预算）则先落块
        List<List<String>> group = new ArrayList<>();
        int groupCost = 0;
        for (List<String> row : rows) {
            int rowCost = renderKeyValueRow(headers, row).length();
            boolean overCap = group.size() >= maxRows;
            boolean overBudget = !group.isEmpty() && groupCost + rowCost > budget;
            if (overCap || overBudget) {
                result.add(buildDraft(block, ctx, headers, group));
                group = new ArrayList<>();
                groupCost = 0;
            }
            group.add(row);
            groupCost += rowCost;
        }
        result.add(buildDraft(block, ctx, headers, group));
        return ChunkDraft.pieces(result);
    }

    private ChunkDraft buildDraft(TableBlock block, ChunkContext ctx, List<String> headers, List<List<String>> rows) {
        ChunkMetadata metadata = ChunkMetadata.builder()
                .outlinePath(ctx.outlinePath())
                .provenance(block.provenance())
                .build();
        // 章节路径由装配器统一拼进向量文本，此处只给 key-value 正文，避免重复前缀
        return ChunkDraft.of(renderMarkdownTable(headers, rows), renderKeyValueRows(headers, rows), metadata);
    }

    private String renderKeyValueRows(List<String> headers, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        for (List<String> row : rows) {
            String line = renderKeyValueRow(headers, row);
            if (line.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
    }

    /**
     * 单行渲染成 {@code 列名: 值}，"; " 拼接、跳过空值、整行空返回空串；同时用作预算切分的行体量度量
     */
    private String renderKeyValueRow(List<String> headers, List<String> row) {
        StringBuilder line = new StringBuilder();
        for (int c = 0; c < row.size(); c++) {
            String value = row.get(c);
            if (value == null || value.isEmpty()) {
                continue;
            }
            String key = c < headers.size() ? headers.get(c) : "";
            if (!line.isEmpty()) {
                line.append("; ");
            }
            if (!key.isEmpty()) {
                line.append(oneLine(key)).append(": ");
            }
            line.append(oneLine(value));
        }
        return line.toString();
    }

    /**
     * 把 cell 内换行压成空格：key 与 value 之间夹一个断行会影响检索
     */
    private static String oneLine(String text) {
        return text.replaceAll("\\r\\n|\\r|\\n", " ");
    }

    private String renderMarkdownTable(List<String> headers, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        appendRow(sb, headers);
        appendSeparator(sb, headers.size());
        for (List<String> row : rows) {
            appendRow(sb, row);
        }
        if (!sb.isEmpty() && sb.charAt(sb.length() - 1) == '\n') {
            sb.deleteCharAt(sb.length() - 1);
        }
        return sb.toString();
    }

    private void appendRow(StringBuilder sb, List<String> cells) {
        sb.append('|');
        for (String cell : cells) {
            sb.append(' ').append(sanitizeCell(cell)).append(" |");
        }
        sb.append('\n');
    }

    /**
     * 清洗 cell 以适配 markdown 表格语法
     * <p>
     * 单元格内换行（Excel Alt+Enter）转 {@code <br>}，裸换行会从中间截断表格行、使整块退化成普通段落；
     * 竖线转义，cell 内的字面 {@code |} 会被误判为列分隔
     */
    private String sanitizeCell(String cell) {
        if (cell == null || cell.isEmpty()) {
            return "";
        }
        return cell.replace("|", "\\|").replaceAll("\\r\\n|\\r|\\n", "<br>");
    }

    private void appendSeparator(StringBuilder sb, int colCount) {
        sb.append('|');
        sb.append("---|".repeat(Math.max(0, colCount)));
        sb.append('\n');
    }

}
```

### 6.2c-10 `core/chunk/blockaware/HtmlTableChunker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.parser.model.HtmlTableBlock;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTML 表格 chunker：按 tr 边界切分，每块重复表头行并包回完整 table
 * <p>
 * 不转成管道表：合并单元格与单元格内的换行在展开成二维表时会失真，展示与检索都用同一份 HTML
 */
@Component
public class HtmlTableChunker implements BlockChunker<HtmlTableBlock> {

    private static final Pattern ROW = Pattern.compile("<tr\\b[^>]*>.*?</tr>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /**
     * 值为 1 的 colspan / rowspan 不表达任何合并，MinerU 却逐格都写，一张十来行的表能被它撑到三倍
     */
    private static final Pattern NO_OP_SPAN = Pattern.compile("\\s+(?:colspan|rowspan)\\s*=\\s*[\"']?1[\"']?",
            Pattern.CASE_INSENSITIVE);

    private static final String TABLE_CLOSE = "</table>";

    @Override
    public Class<HtmlTableBlock> blockType() {
        return HtmlTableBlock.class;
    }

    @Override
    public List<ChunkDraft> chunk(HtmlTableBlock block, ChunkContext ctx) {
        if (block == null || !StringUtils.hasText(block.html())) {
            return List.of();
        }
        ChunkMetadata metadata = ChunkMetadata.builder()
                .outlinePath(ctx.outlinePath())
                .provenance(block.provenance())
                .build();

        String html = NO_OP_SPAN.matcher(block.html()).replaceAll("");
        List<String> rows = splitRows(html);
        // 只有表头或压根扫不出行：没有可切的边界，原样落块，宁可超预算也不切在标签中间
        if (rows.size() < 2) {
            return List.of(ChunkDraft.of(html, metadata));
        }

        String open = openTag(html);
        String header = rows.get(0);
        int maxRows = Math.max(1, ctx.budget().rowsPerChunk());
        // 整张表撑得住容忍上限就不切，切开后每块虽重带表头，跨块的行间对比仍然做不了
        int budget = rows.size() - 1 <= maxRows && html.length() <= ctx.budget().toleranceChars()
                ? ctx.budget().toleranceChars()
                : Math.max(1, ctx.budget().maxChars());
        // 外壳与表头每块都要重复，先从预算里扣掉，否则渲染出来必然超
        int overhead = open.length() + TABLE_CLOSE.length() + header.length();

        List<ChunkDraft> result = new ArrayList<>();
        List<String> group = new ArrayList<>();
        int groupLen = 0;
        for (String row : rows.subList(1, rows.size())) {
            boolean overCap = group.size() >= maxRows;
            boolean overBudget = !group.isEmpty() && overhead + groupLen + row.length() > budget;
            if (overCap || overBudget) {
                result.add(ChunkDraft.of(render(open, header, group), metadata));
                group = new ArrayList<>();
                groupLen = 0;
            }
            group.add(row);
            groupLen += row.length();
        }
        result.add(ChunkDraft.of(render(open, header, group), metadata));
        return ChunkDraft.pieces(result);
    }

    /**
     * 切出各 tr 片段（含标签本身），首个即表头行
     */
    private static List<String> splitRows(String html) {
        List<String> rows = new ArrayList<>();
        Matcher matcher = ROW.matcher(html);
        while (matcher.find()) {
            rows.add(matcher.group());
        }
        return rows;
    }

    /**
     * 取原始 table 开标签而非写死，作者写在上面的 border / class 等属性得跟着每一块走
     */
    private static String openTag(String html) {
        int end = html.indexOf('>');
        return end < 0 ? "<table>" : html.substring(0, end + 1);
    }

    private static String render(String open, String header, List<String> rows) {
        StringBuilder sb = new StringBuilder(open).append(header);
        for (String row : rows) {
            sb.append(row);
        }
        return sb.append(TABLE_CLOSE).toString();
    }
}
```

### 6.2c-11 `core/chunk/blockaware/ChunkPacker.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.core.chunk.model.ChunkBudget;
import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.parser.model.AssetRef;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 块打包器：以「相邻两个标题之间」为一节，按体量把节装配成块
 * <p>
 * 切口只落在节边界上，故不做块级重叠：重叠是为了防答案被切断，而节边界处没有被切断的句子。
 * 唯一的例外是整节超出容忍上限时的节内切分，那一层的重叠由 {@code TextSplitter} 在切段落时负责
 */
@Component
public class ChunkPacker {

    /**
     * 合并时块间分隔符，保留段落 / 列表边界
     */
    private static final String SEPARATOR = "\n\n";

    /**
     * 最小块体量取块大小的几分之一：低于它的量不足以独立成块，宁可并进下一节也不单独落地
     */
    private static final int MIN_CHARS_DIVISOR = 4;

    /**
     * 打包成块
     * <p>
     * 一节整体不超容忍上限就是原子的，要么整节并进当前块要么整节自己成块；超出的才在节内按体量切开
     *
     * @param drafts 切分产出的有序草稿
     * @param budget 分块预算，合并上限取 {@link ChunkBudget#maxChars()}
     */
    public List<ChunkDraft> pack(List<ChunkDraft> drafts, ChunkBudget budget) {
        if (drafts == null || drafts.size() <= 1) {
            return drafts == null ? List.of() : drafts;
        }

        int maxChars = budget.maxChars();
        int minChars = Math.max(1, maxChars / MIN_CHARS_DIVISOR);
        List<ChunkDraft> result = new ArrayList<>();
        List<ChunkDraft> buffer = new ArrayList<>();

        for (List<ChunkDraft> section : splitSections(drafts)) {
            int sectionLen = totalLength(section);
            if (sectionLen > budget.toleranceChars()) {
                buffer = packWithin(buffer, section, budget, minChars, result);
                continue;
            }
            if (!buffer.isEmpty() && breakBefore(totalLength(buffer), sectionLen, minChars, budget)) {
                flush(buffer, result, budget, minChars);
                buffer = new ArrayList<>();
            }
            buffer.addAll(section);
            // 原子节本身可以超预算，落进空缓冲区就是一块超预算的块，不必也不能再拆
            if (totalLength(buffer) > maxChars) {
                flush(buffer, result, budget, minChars);
                buffer = new ArrayList<>();
            }
        }
        flush(buffer, result, budget, minChars);
        return result;
    }

    /**
     * 到了下一节的边界要不要断开
     * <p>
     * minChars 管下限、maxChars 管目标，两条职责不共用一个阈值：让「攒够 minChars 就断」兼任断点判据，
     * 等于把下限变成事实上的目标——标题密集的文档配 1024 也只切得出 300 上下的块
     */
    private static boolean breakBefore(int bufferLen, int sectionLen, int minChars, ChunkBudget budget) {
        // 还不够一块：并进来即便超预算也认，容忍上限才是底线
        if (bufferLen < minChars) {
            return bufferLen + SEPARATOR.length() + sectionLen > budget.toleranceChars();
        }
        // 装得下就继续装：节边界只是候选断点，装不下时才真断
        return bufferLen + SEPARATOR.length() + sectionLen > budget.maxChars();
    }

    /**
     * 按标题切节：标题起一节，标题之前的散块自成一节
     */
    private static List<List<ChunkDraft>> splitSections(List<ChunkDraft> drafts) {
        List<List<ChunkDraft>> sections = new ArrayList<>();
        List<ChunkDraft> current = new ArrayList<>();
        for (ChunkDraft draft : drafts) {
            if (draft.heading() && !current.isEmpty()) {
                sections.add(current);
                current = new ArrayList<>();
            }
            current.add(draft);
        }
        if (!current.isEmpty()) {
            sections.add(current);
        }
        return sections;
    }

    /**
     * 节内切分：整节撑破容忍上限时逐草稿贪心累加，返回未落块的残留缓冲区
     * <p>
     * 残留交回上层而不就地落块，让它有机会与下一节合并——否则一节的尾巴总是单独成块
     *
     * @param carried 上一节留下的缓冲区，一并参与本节的累加
     */
    private static List<ChunkDraft> packWithin(List<ChunkDraft> carried, List<ChunkDraft> section,
                                               ChunkBudget budget, int minChars, List<ChunkDraft> result) {
        int maxChars = budget.maxChars();
        List<ChunkDraft> buffer = new ArrayList<>(carried);
        for (ChunkDraft draft : section) {
            int addLen = contentLength(draft);
            // 自身已顶满块大小、或本就是 Block 被切开的一片：原样落块，只把紧邻的前导语捎进去
            if (draft.piece() || addLen >= maxChars) {
                List<ChunkDraft> leadIn = pollLeadIn(buffer, draft, budget);
                flush(buffer, result, budget, minChars);
                List<ChunkDraft> parts = new ArrayList<>(leadIn);
                parts.add(draft);
                result.add(parts.size() == 1 ? draft : merge(parts));
                buffer = new ArrayList<>();
                continue;
            }
            if (!buffer.isEmpty() && totalLength(buffer) + SEPARATOR.length() + addLen > maxChars) {
                flush(buffer, result, budget, minChars);
                buffer = new ArrayList<>();
            }
            buffer.add(draft);
        }
        return buffer;
    }

    /**
     * 取出可并入大块的前导语，取到的草稿已从缓冲区移除，取不到返回空列表
     * <p>
     * 表格的「保证金单位为元」、代码块的用途说明都写在前一段里，甩成孤块等于把检索入口与内容拆开
     */
    private static List<ChunkDraft> pollLeadIn(List<ChunkDraft> buffer, ChunkDraft target, ChunkBudget budget) {
        int limit = budget.maxChars();
        int taken = 0;
        int from = buffer.size();
        while (from > 0) {
            int next = taken + SEPARATOR.length() + contentLength(buffer.get(from - 1));
            if (next > limit) {
                break;
            }
            taken = next;
            from--;
        }
        if (from == buffer.size() || contentLength(target) + taken > budget.toleranceChars()) {
            return List.of();
        }
        List<ChunkDraft> leadIn = new ArrayList<>(buffer.subList(from, buffer.size()));
        buffer.subList(from, buffer.size()).clear();
        return leadIn;
    }

    /**
     * 缓冲区落块，不足最小块体量的余量并回上一块
     * <p>
     * 这是「不产出小于 minChars 的块」的兜底：文档结尾、以及一节撑破容忍上限后剩下的尾巴，都可能是
     * 二十来字的碎屑，单独成块既召不回也白占一个 topK 名额，并回去哪怕跨了节也划算
     */
    private static void flush(List<ChunkDraft> buffer, List<ChunkDraft> result,
                              ChunkBudget budget, int minChars) {
        if (buffer.isEmpty()) {
            return;
        }
        ChunkDraft packed = buffer.size() == 1 ? buffer.get(0) : merge(buffer);
        if (!result.isEmpty() && contentLength(packed) < minChars) {
            ChunkDraft previous = result.get(result.size() - 1);
            if (contentLength(previous) + SEPARATOR.length() + contentLength(packed) <= budget.toleranceChars()) {
                result.set(result.size() - 1, merge(List.of(previous, packed)));
                return;
            }
        }
        result.add(packed);
    }

    /**
     * 合并多块：展示文本与检索正文分别拼接，资产取并集，章节路径取各块的公共前缀
     * <p>
     * 检索正文按"显式值优先、否则回落展示文本"逐块拼接：图片块的检索正文特意去掉了 URL 噪声，
     * 一律取展示文本会让向量退化成带 URL 的文本；路径取公共前缀而非其中某一块的，
     * 前导语可能来自上一节，取大块那份等于把上一节的内容记到本节名下
     */
    private static ChunkDraft merge(List<ChunkDraft> parts) {
        StringBuilder content = new StringBuilder();
        StringBuilder body = new StringBuilder();
        boolean hasExplicitBody = false;
        boolean heading = false;
        List<AssetRef> assets = new ArrayList<>();

        for (ChunkDraft draft : parts) {
            appendPart(content, draft.content());
            appendPart(body, draft.effectiveBody());
            hasExplicitBody |= draft.hasExplicitBody();
            heading |= draft.heading();
            assets.addAll(draft.metadata().assets());
        }

        ChunkMetadata merged = ChunkMetadata.builder()
                .outlinePath(parts.get(0).metadata().outlinePath().subList(0, commonPrefixLength(parts)))
                .assets(assets)
                .provenance(parts.get(0).metadata().provenance())
                .build();
        return new ChunkDraft(content.toString(), hasExplicitBody ? body.toString() : null,
                merged, false, heading);
    }

    private static int commonPrefixLength(List<ChunkDraft> drafts) {
        List<String> first = drafts.get(0).metadata().outlinePath();
        int common = first.size();
        for (ChunkDraft draft : drafts) {
            common = Math.min(common, commonPrefixLength(first, draft.metadata().outlinePath()));
        }
        return common;
    }

    private static int commonPrefixLength(List<String> a, List<String> b) {
        int limit = Math.min(a.size(), b.size());
        int i = 0;
        while (i < limit && Objects.equals(a.get(i), b.get(i))) {
            i++;
        }
        return i;
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (!StringUtils.hasText(part)) {
            return;
        }
        if (!sb.isEmpty()) {
            sb.append(SEPARATOR);
        }
        sb.append(part);
    }

    /**
     * 多个草稿拼起来的长度，含它们之间的分隔符
     */
    private static int totalLength(List<ChunkDraft> drafts) {
        int len = 0;
        for (int i = 0; i < drafts.size(); i++) {
            len += (i == 0 ? 0 : SEPARATOR.length()) + contentLength(drafts.get(i));
        }
        return len;
    }

    private static int contentLength(ChunkDraft draft) {
        return StringUtils.hasText(draft.content()) ? draft.content().length() : 0;
    }
}
```

### 6.2c-12 `core/chunk/blockaware/BlockAwareChunkerDispatcher.java`

```java
package org.example.testrag.core.chunk.blockaware;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.chunk.model.Chunk;
import org.example.testrag.core.chunk.model.ChunkAssembler;
import org.example.testrag.core.chunk.model.ChunkBudget;
import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.HeadingBlock;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 分块调度器：Block 类型 → chunker 查表分发，同一类型被两个 chunker 认领时启动即失败
 * <p>
 * 标题先更新章节路径再照常分发，于是它拿到的是含自己在内的路径，与其后正文同节而自然同块；
 * 流程固定为分发产草稿 → 按节打包 → 统一装配，装配留在末端是因为向量文本要拼章节前缀，
 * 而打包只能发生在拼前缀之前
 */
@Component
public class BlockAwareChunkerDispatcher {

    private final HeadingHandler headingHandler;
    private final ChunkPacker chunkPacker;
    private final Map<Class<? extends Block>, BlockChunker<?>> registry;

    public BlockAwareChunkerDispatcher(HeadingHandler headingHandler,
                                       ChunkPacker chunkPacker,
                                       List<BlockChunker<?>> chunkers) {
        this.headingHandler = headingHandler;
        this.chunkPacker = chunkPacker;
        Map<Class<? extends Block>, BlockChunker<?>> table = new HashMap<>();
        for (BlockChunker<?> chunker : chunkers) {
            BlockChunker<?> previous = table.put(chunker.blockType(), chunker);
            if (previous != null) {
                throw new ServiceException(String.format(
                        "Block 分块器注册冲突：类型=%s 同时被 %s 与 %s 认领",
                        chunker.blockType().getSimpleName(),
                        previous.getClass().getSimpleName(), chunker.getClass().getSimpleName()));
            }
        }
        this.registry = Map.copyOf(table);
    }

    /**
     * 把 Block 列表切分为有序块，序号从 0 单调递增
     */
    public List<Chunk> dispatch(List<Block> blocks, ChunkBudget budget) {
        if (blocks == null || blocks.isEmpty()) {
            return List.of();
        }

        HeadingHandler.Outline outline = HeadingHandler.Outline.EMPTY;
        List<ChunkDraft> drafts = new ArrayList<>();
        for (Block block : blocks) {
            if (block instanceof HeadingBlock heading) {
                outline = headingHandler.update(outline, heading);
            }
            drafts.addAll(chunkOne(block, ChunkContext.of(outline.path(), budget)));
        }

        return ChunkAssembler.assembleAll(chunkPacker.pack(drafts, budget));
    }

    @SuppressWarnings("unchecked")
    private List<ChunkDraft> chunkOne(Block block, ChunkContext ctx) {
        BlockChunker<Block> chunker = (BlockChunker<Block>) registry.get(block.getClass());
        if (chunker == null) {
            throw new ServiceException("没有 chunker 认领 Block 类型：" + block.getClass().getName());
        }
        return chunker.chunk(block, ctx);
    }
}
```

> **6.2c 编译门**：`.\mvnw.cmd -DskipTests compile` 通过后再进 6.2d。

### 6.2d-1 `core/chunk/ChunkingService.java`

```java
package org.example.testrag.core.chunk;

import org.example.testrag.core.chunk.blockaware.BlockAwareChunkerDispatcher;
import org.example.testrag.core.chunk.model.Chunk;
import org.example.testrag.core.chunk.model.ChunkAssembler;
import org.example.testrag.core.chunk.model.ChunkDraft;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.parser.BlockTextRenderer;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.knowledge.ingestion.ChunkBudget;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 分块入口：解析产出的 Block 列表 → 成品块
 * <p>
 * 只有两个分支，分支依据是预算而不是用户选的策略：整文档单块，或按 Block 类型分发
 */
@Service
@RequiredArgsConstructor
public class ChunkingService {

    private final BlockAwareChunkerDispatcher blockAwareChunkerDispatcher;

    /**
     * 切分为块列表，序号从 0 单调递增，无可切内容时返回空列表
     *
     * @param budget 分块预算，整文档模式由 {@link ChunkBudget#isWholeDocument()} 表达
     */
    public List<Chunk> chunk(List<Block> blocks, ChunkBudget budget) {
        if (budget.isWholeDocument()) {
            return wholeDocument(blocks);
        }
        return blockAwareChunkerDispatcher.dispatch(blocks, budget);
    }

    private List<Chunk> wholeDocument(List<Block> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return List.of();
        }
        String whole = BlockTextRenderer.render(blocks);
        if (!StringUtils.hasText(whole)) {
            return List.of();
        }
        ChunkMetadata metadata = ChunkMetadata.builder()
                .provenance(blocks.get(0).provenance())
                .build();
        return List.of(ChunkAssembler.assemble(0, ChunkDraft.of(whole, metadata)));
    }
}
```

---

## 5. 配置与依赖：本阶段无任何变更

- **pom.xml 不动**：hutool-all 5.8.37（雪花 ID）、spring-core（`StringUtils`）、lombok（`@Builder`/`@RequiredArgsConstructor`）均已具备。
- **application.yml 不动**：分块参数全部来自用户上传时提交的 `IngestionSpec.budget()`，没有部署级配置项。
- **不新增 @Configuration**：10 个 stereotype 注解组件靠组件扫描 + `List<BlockChunker<?>>` 注入自动装配。

---

## 6. 验收（四批源码落地后执行）

### 6.1 编译门（必过）

```powershell
.\mvnw.cmd -DskipTests compile
```

### 6.2 行为核对（建议用一个纯 JUnit 5 单测，不起 Spring 容器，手工 new 全套组件）

在 `src/test/java/org/example/testrag/core/chunk/ChunkingServiceBehaviorTest.java` 新建**临时**核对测试，
断言以下行为；核对完成后可删除（与 6.1 的临时验证代码同等待遇）：

```java
package org.example.testrag.core.chunk;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.chunk.blockaware.BlockAwareChunkerDispatcher;
import org.example.testrag.core.chunk.blockaware.BlockChunker;
import org.example.testrag.core.chunk.blockaware.ChunkPacker;
import org.example.testrag.core.chunk.blockaware.CodeChunker;
import org.example.testrag.core.chunk.blockaware.HeadingChunker;
import org.example.testrag.core.chunk.blockaware.HeadingHandler;
import org.example.testrag.core.chunk.blockaware.HtmlTableChunker;
import org.example.testrag.core.chunk.blockaware.ImageChunker;
import org.example.testrag.core.chunk.blockaware.ListChunker;
import org.example.testrag.core.chunk.blockaware.ParagraphChunker;
import org.example.testrag.core.chunk.blockaware.TableChunker;
import org.example.testrag.core.chunk.model.Chunk;
import org.example.testrag.core.parser.model.AssetRef;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.HeadingBlock;
import org.example.testrag.core.parser.model.ImageBlock;
import org.example.testrag.core.parser.model.ParagraphBlock;
import org.example.testrag.core.parser.model.Provenance;
import org.example.testrag.core.parser.model.TableBlock;
import org.example.testrag.knowledge.ingestion.ChunkBudget;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChunkingServiceBehaviorTest {

    private static final List<BlockChunker<?>> ALL_CHUNKERS = List.of(
            new HeadingChunker(), new ParagraphChunker(), new TableChunker(),
            new HtmlTableChunker(), new ImageChunker(), new CodeChunker(), new ListChunker());

    private ChunkingService service() {
        return new ChunkingService(
                new BlockAwareChunkerDispatcher(new HeadingHandler(), new ChunkPacker(), ALL_CHUNKERS));
    }

    @Test
    void 整文档预算产出单块且序号为零() {
        List<Block> blocks = List.of(
                new HeadingBlock(Provenance.ofFile("a.md"), 1, "标题"),
                new ParagraphBlock(Provenance.ofFile("a.md"), "正文内容"));
        List<Chunk> chunks = service().chunk(blocks, ChunkBudget.wholeDocument());
        assertEquals(1, chunks.size());
        assertEquals(0, chunks.get(0).index());
        assertFalse(chunks.get(0).embeddingText().isBlank());
        assertTrue(chunks.get(0).content().contains("标题"));
    }

    @Test
    void 空输入与空渲染返回空列表() {
        assertEquals(List.of(), service().chunk(List.of(), ChunkBudget.defaults()));
        assertEquals(List.of(), service().chunk(null, ChunkBudget.wholeDocument()));
    }

    @Test
    void 章节路径弹栈正确且序号连续() {
        List<Block> blocks = List.of(
                new HeadingBlock(Provenance.ofFile("a.md"), 1, "第一章"),
                new ParagraphBlock(Provenance.ofFile("a.md"), "一章正文。".repeat(200)),
                new HeadingBlock(Provenance.ofFile("a.md"), 2, "1.1 小节"),
                new ParagraphBlock(Provenance.ofFile("a.md"), "小节正文。".repeat(200)),
                new HeadingBlock(Provenance.ofFile("a.md"), 1, "第二章"),
                new ParagraphBlock(Provenance.ofFile("a.md"), "二章正文。".repeat(200)));
        List<Chunk> chunks = service().chunk(blocks, new ChunkBudget(300, 37, 5));
        assertFalse(chunks.isEmpty());
        for (int i = 0; i < chunks.size(); i++) {
            assertEquals(i, chunks.get(i).index());
            assertFalse(chunks.get(i).chunkId().isBlank());
        }
    }

    @Test
    void 表格展示为管道表而向量文本为键值对() {
        TableBlock table = new TableBlock(
                Provenance.ofExcelCell("b.xlsx", "Sheet1"),
                List.of("姓名", "城市"),
                List.of(List.of("张三", "北京"), List.of("李四", "上海")));
        List<Chunk> chunks = service().chunk(List.of(table), new ChunkBudget(4000, 200, 5));
        assertEquals(1, chunks.size());
        assertTrue(chunks.get(0).content().contains("| 姓名 | 城市 |"));
        assertTrue(chunks.get(0).embeddingText().contains("姓名: 张三"));
        assertFalse(chunks.get(0).embeddingText().contains("---|"));
        assertEquals("Sheet1", chunks.get(0).metadata().outlinePath().get(0));
    }

    @Test
    void 图片块向量文本不含URL() {
        ImageBlock image = new ImageBlock(
                Provenance.ofFile("c.md"),
                new AssetRef("https://cdn.example.com/a.png", "image/png"),
                "图1", null, "一张流程图，展示下单链路");
        List<Chunk> chunks = service().chunk(List.of(image), ChunkBudget.defaults());
        assertEquals(1, chunks.size());
        assertTrue(chunks.get(0).content().contains("https://cdn.example.com/a.png"));
        assertFalse(chunks.get(0).embeddingText().contains("https://"));
        assertEquals(1, chunks.get(0).metadata().assets().size());
    }

    @Test
    void 同一Block类型被两个chunker认领时抛ServiceException() {
        List<BlockChunker<?>> duplicated = List.of(
                new HeadingChunker(), new ParagraphChunker(), new TableChunker(),
                new HtmlTableChunker(), new ImageChunker(), new CodeChunker(), new ListChunker(),
                new HeadingChunker());
        assertThrows(ServiceException.class, () ->
                new BlockAwareChunkerDispatcher(new HeadingHandler(), new ChunkPacker(), duplicated));
    }

    @Test
    void 预算非法值构造期拦截() {
        assertThrows(IllegalArgumentException.class, () -> new ChunkBudget(0, 0, 10));
        assertThrows(IllegalArgumentException.class, () -> new ChunkBudget(100, 100, 10));
        assertThrows(IllegalArgumentException.class, () -> new ChunkBudget(100, 0, 0));
    }
}
```

运行：

```powershell
.\mvnw.cmd -Dtest=ChunkingServiceBehaviorTest test
```

> 若 `Provenance.ofFile` / `ofExcelCell` 或各 Block record 的构造签名与 6.1 落地版本有出入，以 6.1 实际源码为准微调测试入参（不要改主代码去迁就测试）。
> `ImageBlock` 用的是 5 参完整构造（含 description）；4 参便捷构造没有 description。

### 6.3 人工核对要点（测试通过后逐条过一遍）

1. 7 个 chunker 的 `@Component` 全部被调度器收齐：启动应用无「没有 chunker 认领 Block 类型」异常（6.4 才真正调用，但容器要能正常启动）。
2. `Chunk` 的 `content` 与 `embeddingText` 双文本语义：标题井号只在 content；表格管道语法只在 content；图片 URL 只在 content。
3. 切分边界：构造超长段落（>3072 字，即 1024×3）时才被切，且切口落在 `。！？.!?` 或换行附近，片与片之间有 overlap。
4. 碎屑回并：文档末尾不足 256 字（1024/4）的尾块被并入上一块。
5. `ChunkMetadata.toMap()` 的 snake_case 键：`assets` / `source_file` / `sheet_name`，空值不写入。
6. 全项目 grep 确认：除 `knowledge.ingestion` 三个既有文件与本层 3 个 import 外，没有出现第二个 `ChunkBudget` 定义；没有残留 `com.nageoffer` 包名、没有 License 头、没有 `@LogRecord`。

---

## 7. 完成边界（本阶段做到哪、不做什么）

- **做到**：`core.chunk` 19 个文件、编译通过、行为核对通过、应用可正常启动。
- **不做**：不建 chunk 数据库表 / DO / Mapper（6.4）；不接嵌入模型与 `EmbeddedChunk` 写入（6.3）；
  不接上传 / 重切接口与 Controller；不迁移 `ChunkBudget`（D4=A）；不写部署级 yml。
- 下一阶段（按既定顺序 A）：**6.3 嵌入 + pgvector 向量存储**，届时 `EmbeddedChunk` 迎来第一个调用方。
