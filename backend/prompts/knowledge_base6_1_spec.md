# 阶段 6.1 解析器框架 复刻 Spec（testrag ← ragent）

> 目标：在 `E:\IdeaProjects\testrag\backend`（单 module，包根 `org.example.testrag`）一比一复刻
> ragent（`E:\IdeaProjects\ragent`，包根 `com.nageoffer.ai.ragent`）的 `core/parser` 解析器框架。
> 蓝本目录：`ragent/bootstrap/src/main/java/com/nageoffer/ai/ragent/core/parser/`（共 29 个文件）。
> 本文档是「可复制复刻提示词」的总纲 + 6.1a 完整源码；后续 6.1b~6.1f 的逐行源码随各子阶段提示词给出。

---

## 0. 硬约束（沿用项目既有约定）

1. **不简化**：守卫/事务/状态机/校验/路由/自检逻辑 100% 保留；依赖未就绪才允许桩替，且必须显式标注。
2. **永久忽略 `@LogRecord` 与 `bizChangeLogContext`**（testrag 不引入 mzt-biz-log）。
3. 交付形态（本轮已确认）：**保留 `spec.md` + `tasks.md` 文件**（`prompts/knowledge_base6_1_spec.md`、`prompts/knowledge_base6_1_tasks.md`），
   源码全文随 spec §5 与配套附件给出——`prompts/knowledge_base6_1_part2_text_excel.md`（6.1b/6.1c）、
   `prompts/knowledge_base6_1_part3_mineru_image.md`（6.1-infra/6.1d/6.1e）；仍**不由我直接创建/修改 testrag 源码文件**。
4. 包名映射：
   - `com.nageoffer.ai.ragent.core.parser.*` → `org.example.testrag.core.parser.*`
   - `framework.exception.ClientException` → `common.convention.exception.ClientException`
   - `framework.exception.ServiceException` → `common.convention.exception.ServiceException`
   - 返回结构 `Results/Result`；`UserContext`（本阶段不涉及）
5. 蓝图文件头部的 Apache License 块 **在 testrag 中一律删除**（与 testrag 现有文件风格一致，直接以 `package` 开头）。
6. 异常复用：`ServiceException`（系统/解析失败）与 `ClientException`（路由不到、参数问题）二者均已存在，见
   [ServiceException.java](file:///e:/IdeaProjects/testrag/backend/src/main/java/org/example/testrag/common/convention/exception/ServiceException.java)。

---

## 1. 范围与子阶段拆分

6.1 体量约 29 个类，且 **`ParserRegistry` 的启动自检要求「全部 21 个对外声明的扩展名在 FAST 档被精确认领」**，
因此 PDF/Office 类（MinerU）与图片类（Image）解析器**缺一不可**，否则应用启动即失败。故 6.1 必须整批落地，
但可按下列顺序分次交付提示词：

| 子阶段 | 内容 | 文件数 | 可独立编译 | 启动自检通过 |
|---|---|---|---|---|
| **6.1a** | 框架骨架：Block 模型体系 + `DocumentParser` + `ParserType` + `ParseProfile`（沿用现有，不迁移）+ `ParserRegistry` + `MimeTypeDetector` + `TextCleanupUtil` + `BlockTextRenderer` | 17 新建 | ✗（无解析器实现，注册表为空但可编译；`selfCheck()` 会失败） | ✗ |
| **6.1b** | 本地文本解析器：`TikaDocumentParser`、`MarkdownDocumentParser`、`CsvDocumentParser` | 3 | ✓ | ✗（还缺 pdf/office/image） |
| **6.1c** | Excel POI 解析器：`ExcelDocumentParser` + `ExcelTableNormalizer` + `ExcelValueFormatter` + `ExcelHyperlinkResolver` | 4 | ✓ | ✗（还缺 image） |
| **6.1-infra** | testrag 缺失的依赖补充：`config/HttpClientConfig`（`@Bean("syncHttpClient")`，MinerU + VLM 共用）、`config/AiProviderProperties`（绑定 `ai.providers`）、`config/AiVlmProperties`（绑定 `ai.vlm`） | 3 | ✓ | ✗（还缺 pdf/office/image） |
| **6.1d** | MinerU SaaS 解析器：`mineru/` 全量 9 文件 | 9 | ✓ | ✗（还缺 image） |
| **6.1e** | 图片解析器 + VLM 真实现：`ImageDocumentParser`、`ImageParseProperties`、`rag/infra/vlm/VlmService`、`SiliconFlowVlmService`（**接 SiliconFlow VL 模型**） | 4 | ✓ | ✓ |
| **6.1f** | 收尾：pom 依赖、`application.yml`、`IngestionSpecSchemaProvider` 改造（消解 TODO）+ 重启自检验收 | 改 3 | ✓ | ✓ |

> **关键**：`selfCheck()` 只在 6.1e 之后才可能通过。中间任何一次启动失败属**预期**，不要误判为代码错误。

---

## 2. 包名映射与「重复类」决策

### 2.1 `ParseProfile` —— **保持 `knowledge.ingestion` 原位（已确认：决策 A，零改动）**

- ragent：`com.nageoffer.ai.ragent.core.parser.registry.ParseProfile`
- testrag 现状：[ParseProfile.java](file:///e:/IdeaProjects/testrag/backend/src/main/java/org/example/testrag/knowledge/ingestion/ParseProfile.java)（内容与蓝本**一字不差**）
- **已确认决策 A（零改动）**：`ParseProfile` **不迁移**，保留 `org.example.testrag.knowledge.ingestion.ParseProfile`。
  - `knowledge/ingestion` 内**零改动**：`IngestionSpec` / `IngestionSpecCodec` / `IngestionSpecSchemaProvider`
    与该枚举同包，本就没有 import 语句，无需任何重指向（已 grep 确认 `src/main/java` 下无 `knowledge.ingestion.ParseProfile` 全限定引用）。
  - 仅**本次新增的 `core.parser` 类**需 `import org.example.testrag.knowledge.ingestion.ParseProfile;`
    （涉及 `DocumentParser`、`ParserRegistry`）。
  - 代价（诚实标注）：`core.parser` 反向依赖 `knowledge.ingestion`，与蓝本分层方向相反（蓝本是 `knowledge → core`）；
    本阶段接受倒置换取零改动。**若后续要拉齐层次**，再整体迁到 `core.parser.registry`（原决策 B），届时一并改上述两处 import 即可。

### 2.2 `ChunkBudget` —— **本阶段不动**

- ragent 在 `core.chunk.model.ChunkBudget`；testrag 现于 `knowledge.ingestion.ChunkBudget`。
- 该类的归属迁移**推迟到 6.2（分块层）**再定，6.1 不触碰，`IngestionSpecSchemaProvider` 继续 import `knowledge.ingestion.ChunkBudget`。

---

## 3. 文件清单（精确路径，相对 `src/main/java/`）

### 6.1a（17 新建，源码全文见本文 §5；`ParseProfile` 沿用现有 `knowledge.ingestion.ParseProfile`，不迁移）
```
org/example/testrag/core/parser/model/Block.java
org/example/testrag/core/parser/model/ParagraphBlock.java
org/example/testrag/core/parser/model/HeadingBlock.java
org/example/testrag/core/parser/model/ListBlock.java
org/example/testrag/core/parser/model/TableBlock.java
org/example/testrag/core/parser/model/HtmlTableBlock.java
org/example/testrag/core/parser/model/ImageBlock.java
org/example/testrag/core/parser/model/CodeBlock.java
org/example/testrag/core/parser/model/AssetRef.java
org/example/testrag/core/parser/model/Provenance.java
org/example/testrag/core/parser/model/ParsedDocument.java
org/example/testrag/core/parser/DocumentParser.java
org/example/testrag/core/parser/ParserType.java
（不新建）`ParseProfile` 沿用现有的 org/example/testrag/knowledge/ingestion/ParseProfile.java ← 见 §2.1（D1=A 零改动）
org/example/testrag/core/parser/registry/ParserRegistry.java
org/example/testrag/core/parser/mime/MimeTypeDetector.java
org/example/testrag/core/parser/TextCleanupUtil.java
org/example/testrag/core/parser/BlockTextRenderer.java
```

### 6.1b ~ 6.1e + 6.1-infra（本地文本 / Excel / MinerU / 图片 + 依赖补齐）
```
org/example/testrag/core/parser/TikaDocumentParser.java
org/example/testrag/core/parser/MarkdownDocumentParser.java
org/example/testrag/core/parser/CsvDocumentParser.java
org/example/testrag/core/parser/excel/ExcelDocumentParser.java
org/example/testrag/core/parser/excel/ExcelTableNormalizer.java
org/example/testrag/core/parser/excel/ExcelValueFormatter.java
org/example/testrag/core/parser/excel/ExcelHyperlinkResolver.java
org/example/testrag/core/parser/mineru/MinerUClient.java
org/example/testrag/core/parser/mineru/MinerUPollingExecutor.java
org/example/testrag/core/parser/mineru/MinerUResultUnpacker.java
org/example/testrag/core/parser/mineru/MinerUDocumentParser.java
org/example/testrag/core/parser/mineru/MinerUProperties.java
org/example/testrag/core/parser/mineru/MinerUStatus.java
org/example/testrag/core/parser/mineru/MinerUTaskState.java
org/example/testrag/core/parser/mineru/BatchUploadTicket.java
org/example/testrag/core/parser/mineru/BatchSubmitRequest.java
org/example/testrag/core/parser/image/ImageDocumentParser.java
org/example/testrag/core/parser/image/ImageParseProperties.java
org/example/testrag/rag/infra/vlm/VlmService.java                ← VLM 接口
org/example/testrag/rag/infra/vlm/SiliconFlowVlmService.java     ← SiliconFlow VL 真实现（接 SiliconFlow 多模态）
org/example/testrag/config/HttpClientConfig.java                 ← @Bean("syncHttpClient")，testrag 原本缺失
org/example/testrag/config/AiProviderProperties.java             ← 绑定 ai.providers（siliconflow 凭证）
org/example/testrag/config/AiVlmProperties.java                  ← 绑定 ai.vlm（VL 模型名）
```
> `mineru/` 蓝本实际为 9 个文件（含 `MinerUProperties`），上表 9 行对应蓝本全量。
>
> **源码全文位置**：6.1b/6.1c 见 `prompts/knowledge_base6_1_part2_text_excel.md`（§6.1b-1~3、§6.1c-1~4）；
> 6.1-infra/6.1d/6.1e 见 `prompts/knowledge_base6_1_part3_mineru_image.md`（§6.1-infra-1~3、§6.1d-1~9、§6.1e-1~4）。

---

## 4. 关键算法与契约

### 4.1 Block 模型体系
- `Block` 为 **`sealed interface`**，`permits` 恰为 7 个实现：`HeadingBlock / ParagraphBlock / TableBlock / HtmlTableBlock / ImageBlock / CodeBlock / ListBlock`。
  不加 Jackson 多态注解，**全程无序列化出入口**（仅存活于解析阶段内存）。
- 各 Block 均为 `record`，首参 `Provenance provenance()`：
  - `ParagraphBlock(provenance, text)`
  - `HeadingBlock(provenance, int level, text)`（level 1-6）
  - `ListBlock(provenance, boolean ordered, List<String> items)`
  - `TableBlock(provenance, List<String> headers, List<List<String>> rows)`
  - `HtmlTableBlock(provenance, String html)`
  - `ImageBlock(provenance, AssetRef asset, String caption, String altText, String description)`
    + **便捷构造** `ImageBlock(provenance, asset, caption, altText)`（description=null）
  - `CodeBlock(provenance, String language, String code)`
- `AssetRef(String publicUrl, String mime)`；`Provenance(String sourceFile, String sheetName)` 含工厂方法
  `ofFile(...)` / `ofExcelCell(...)`。
- `ParsedDocument(List<Block> blocks, Map<String,Object> metadata)` + 工厂 `of(blocks)` / `of(blocks, metadata)`（null 归一为空集）。

### 4.2 `DocumentParser` 接口
```java
String getParserType();                                                        // 取值见 ParserType
ParsedDocument parseStructured(byte[] content, String mimeType, Map<String,Object> options);
Map<ParseProfile, Set<String>> supportedMimeTypes();                           // 档位 → 认领 MIME 集合
```
- MIME 一律小写；支持 `type/*` 通配；精确键优先于通配键。
- 未在请求档位注册 → 回落 `FAST`；仍无 → `ClientException`。
- `ParseProfile` 取 `org.example.testrag.knowledge.ingestion.ParseProfile`（**D1=A，不迁移**，见 §2.1）。

### 4.3 `ParserRegistry` 四档查找 + 启动自检（**一字不改地保留**）
- 构造器注入 `List<DocumentParser>`，按「精确 / 通配」写入两张 `EnumMap<ParseProfile, Map<String, DocumentParser>>`；
  同一 `(档位, MIME)` 被两个解析器认领 → `ServiceException("解析器路由键冲突...")`。
- 查找顺序：**精确+请求档 → 通配+请求档 → 精确+FAST → 通配+FAST → 抛错**，不静默兜底。
- `@PostConstruct selfCheck()`：
  1. 用 Tika 探测 `SUPPORTED_EXTENSIONS`（21 个扩展名）的 MIME，**必须全部被 FAST 档「精确认领」**，否则 `ServiceException`；
  2. **非 FAST 档禁止通配认领**，否则 `ServiceException`；
  3. 通过后 `log.info("解析器注册表就绪 精确键={} 通配键={} 自检扩展名={} 全部精确命中", ...)`。
- `SUPPORTED_EXTENSIONS` = `pdf,doc,docx,ppt,pptx,xls,xlsx,csv,md,markdown,txt,text,html,htm,json,xml,rtf,png,jpg,jpeg,svg`（21 个，硬编码）。
- 其他方法：`find(mime,profile)`（`Optional`，带 `;charset=` 归一化）、`require(...)`（抛 `ClientException`）、
  `profileSensitiveMimeTypes()`（非兜底档命中解析器 ≠ FAST 命中者）、`canParse(mime)`、私有 `lookup/normalize/countKeys`。

### 4.4 MIME 认领矩阵（`supportedMimeTypes()` 汇总，用于冲突核对）

| 解析器 | 档位 | 认领 MIME |
|---|---|---|
| Markdown | FAST | `text/x-web-markdown`, `text/markdown`, `text/x-markdown`, `text/plain` |
| CSV | FAST | `text/csv`, `application/csv`, `text/comma-separated-values` |
| Excel(POI) | FAST | `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`, `application/vnd.ms-excel`, `application/x-tika-msoffice`, `application/x-tika-ooxml` |
| Tika | FAST | `text/*`(通配), `text/html`, `application/json`, `application/xml`, `application/xhtml+xml`, `application/rtf` |
| MinerU | FAST | `application/pdf`, `application/x-pdf`, `application/msword`, `application/vnd.ms-word`, `application/vnd.openxmlformats-officedocument.wordprocessingml.document`, `application/vnd.ms-powerpoint`, `application/vnd.openxmlformats-officedocument.presentationml.presentation`, `application/vnd.openxmlformats-officedocument.presentationml.slideshow` |
| MinerU | FIDELITY | `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`, `application/vnd.ms-excel` |
| Image | FAST | `image/png`, `image/jpeg`, `image/jpg`, `image/svg+xml` |

> 冲突核对结论：Excel(FAST) 与 MinerU(FIDELITY) 同认 `ms-excel`/`xlsx` 属**不同档位**，合法；
> `application/x-tika-msoffice`/`x-ooxml` 仅 Excel(FAST) 认领（纯字节探测无文件名时 xlsx/doc/ppt 会回落到这两个别名）。

### 4.5 工具类
- `MimeTypeDetector.detect(bytes, fileName)`：`new Tika()` 静态共享；`bytes` 空 → `null`；`fileName` 可空。
- `TextCleanupUtil.cleanup(text)`：剥 `\uFEFF` → `[ \t]+\n`→`\n` → `\n{3,}`→`\n\n` → `trim()`。
- `BlockTextRenderer.render(List<Block>)`：Block→纯文本（供 PIPELINE 拍平 / CHUNK 输入共用）；**ImageBlock 先输出 description 再输出 `![](url)`**。

### 4.6 Excel 规范化（`ExcelTableNormalizer`）
`normalize(sheet, DataFormatter, FormulaEvaluator, headerRows)` 五步：
1. `readGrid`（`RETURN_NULL_AND_BLANK`；公式经 `ExcelValueFormatter`；超链接经 `ExcelHyperlinkResolver.wrap`；划删除线 `~~值~~` 包裹）
2. `expandMergedRegions`（合并区左上角值复制到区内每格）
3. `selectNonEmptyColumns`（丢弃表头+数据全程为空的列）
4. `flattenHeaders`（前 N 行展平，相邻同值合并，分隔符 `|`）
5. `collectDataRows`（跳过全空行）
`ExcelDocumentParser` 跳过 `isSheetHidden`/`isSheetVeryHidden` 的 sheet；每个非空 sheet 产 `HeadingBlock(level=1, sheetName)` + `TableBlock`。

### 4.7 MinerU 契约（6.1d）
`MinerUDocumentParser` 走「本地文件批量上传解析」：申请上传链接（`BatchUploadTicket{batchId, uploadUrl}`）→ PUT 源文件字节 →
`MinerUPollingExecutor.submitAndAwait(batchId, timeout)` 轮询 → `downloadZip` → `MinerUResultUnpacker.unpack(zip, sourceFile, documentId)`。
- 限流：`RPermitExpirableSemaphore`（`tryAcquire(maxWaitSeconds, leaseSeconds, SECONDS)`，`finally` 中 `tryRelease`）。
- `@PostConstruct initSemaphore()` 设 `setPermits(concurrencyLimit)`。
- 配置 `@ConfigurationProperties("mineru")`；`ocr` 字段（yaml 写 `mineru.ocr`，非 `is-ocr`）。
- `MinerUStatus(state, zipUrl, errorMessage)` + `MinerUTaskState{RUNNING,DONE,FAILED,UNKNOWN}.parse(raw)`。
- metadata 注入 `minerU.batchId` / `minerU.zipUrl` / `parser` / `mimeType`。
- **testrag 改名**：信号量名 `rag:mineru:parse` → `testrag:mineru:parse`。
- HTTP 客户端用 pom 已有的 `okhttp`，并统一注入 `@Qualifier("syncHttpClient") OkHttpClient`
  （由 6.1-infra 的 `HttpClientConfig` 提供——testrag 原本无该 Bean，属本次补齐项）。
- `MinerUClient` / `MinerUPollingExecutor` / `MinerUResultUnpacker` 三文件**已按蓝本一比一产出**，
  源码全文见 `prompts/knowledge_base6_1_part3_mineru_image.md` §6.1d-6/7/8。

### 4.8 Image 契约 + VLM **真实现**（6.1e，已确认「接 SiliconFlow VL 模型」）
- 蓝本 `ImageDocumentParser` 注入 `VlmService`（ragent `infra.vlm`），**testrag 原本无此组件**；本轮新增并接真实现（**不再用桩**）。
- 新增组件（源码见 `knowledge_base6_1_part3_mineru_image.md` §6.1e-1/2 + §6.1-infra-1/2/3）：
  - `org.example.testrag.rag.infra.vlm.VlmService`：
    `String describeImage(byte[] imageBytes, String mime, String prompt, Integer maxOutputTokens);`
  - `org.example.testrag.rag.infra.vlm.SiliconFlowVlmService`（`@Service`）：OpenAI 兼容多模态协议直连
    `ai.providers.siliconflow`（`url` + `api-key` + `endpoints.chat`，默认 `/v1/chat/completions`），
    请求体 `content = [{type:"text"},{type:"image_url",image_url:{url:"data:<mime>;base64,..."}}]`
    （与蓝本 `RoutingVlmService` 同形）；模型名取 `ai.vlm.model`（默认 `Qwen/Qwen2.5-VL-32B-Instruct`）；
    失败抛 `ServiceException`，无 fallback。
  - 依赖补齐：`config/HttpClientConfig`（`@Bean("syncHttpClient") OkHttpClient`）、
    `config/AiProviderProperties`（`@ConfigurationProperties("ai.providers")`）、`config/AiVlmProperties`（`@ConfigurationProperties("ai.vlm")`）。
- `ImageDocumentParser` 逻辑与蓝本一致：SVG 栅格化（batik，白底、MAX_WIDTH 1600）→ VLM 图生文（描述为空即抛错）
  → `uploadAsset` 上资产桶 → `ImageBlock`。
- **与蓝本的唯一差异（诚实标注）**：蓝本经 `ModelSelector` 多提供方路由 + 模型选择器挑 VLM 候选；
  testrag 当前仅 SiliconFlow 一家，故直连单提供方（无路由 / 无 fallback），对外行为等价。
- **运行期边界（诚实标注）**：`ai.providers.siliconflow.api-key` 未配置时应用仍可启动，
  仅在真正解析图片时报 `ServiceException("VLM 未配置：请检查 ai.providers.siliconflow.api-key")`。
- `MinerUResultUnpacker` 也复用同一 `VlmService` 给 zip 内嵌图做图生文（单张失败只记日志不中断，见 6.1d-8）。

---

## 5. 6.1a 完整源码（可直接复制）

> 以下 17 个文件为 6.1a 的**全部新建文件**，全部按 testrag 包名与风格（已删 License 头）给出。
> **`ParseProfile` 不在此列**（§5.14 仅列出其现有内容供核对）：按 **D1=A** 沿用现有
> `org.example.testrag.knowledge.ingestion.ParseProfile`，**不新建、不迁移、不修改**。

### 5.1 `core/parser/model/Block.java`
```java
package org.example.testrag.core.parser.model;

/**
 * 结构化解析产物的统一基类：解析器输出到 Chunk 之间的内存中间表示，仅存活于解析阶段
 * <p>
 * sealed 保证编译期穷举，新增 Block 类型时所有 switch 必须显式处理；Block 只描述内容本身，章节路径由
 * HeadingHandler 在遍历时累积进 ChunkContext，入库的 markdown 展示文本由各 chunker 在切分阶段渲染；
 * 不带 Jackson 多态注解，全程无序列化出入口
 */
public sealed interface Block
        permits HeadingBlock, ParagraphBlock, TableBlock, HtmlTableBlock, ImageBlock, CodeBlock, ListBlock {

    /**
     * 来源信息：文件、页码 / sheet、bbox / 单元格范围
     */
    Provenance provenance();
}
```

### 5.2 `core/parser/model/ParagraphBlock.java`
```java
package org.example.testrag.core.parser.model;

/**
 * 段落 Block：由 ParagraphChunker 按 token 切分，可跨段落合并到目标长度，但不跨 heading
 *
 * @param text 段落文本，保留链接、图片与行内代码标记而丢掉强调标记；markdown 里内嵌的非表格 HTML
 *             也原样落在此处（表格另走 {@link HtmlTableBlock}），故不能假定它是纯文本
 */
public record ParagraphBlock(
        Provenance provenance,
        String text
) implements Block {
}
```

### 5.3 `core/parser/model/HeadingBlock.java`
```java
package org.example.testrag.core.parser.model;

/**
 * 标题 Block：由 HeadingHandler 消费，自身不产 chunk，只累积进后续 chunk 的 outlinePath
 *
 * @param level markdown 标题级别，1-6
 */
public record HeadingBlock(
        Provenance provenance,
        int level,
        String text
) implements Block {
}
```

### 5.4 `core/parser/model/ListBlock.java`
```java
package org.example.testrag.core.parser.model;

import java.util.List;

/**
 * 列表 Block：由 ListChunker 处理，短列表 atomic、长列表按项分组
 */
public record ListBlock(
        Provenance provenance,
        boolean ordered,
        List<String> items
) implements Block {
}
```

### 5.5 `core/parser/model/TableBlock.java`
```java
package org.example.testrag.core.parser.model;

import java.util.List;

/**
 * 表格 Block：由 TableChunker 按 rowsPerChunk 切分，每个 chunk 都重复带上 headers
 * <p>
 * 到这里合并单元格已被 ExcelTableNormalizer 展开填充，多行表头已展平为单行、列名以竖线拼接如 "财务|收入"
 */
public record TableBlock(
        Provenance provenance,
        List<String> headers,
        List<List<String>> rows
) implements Block {
}
```

### 5.6 `core/parser/model/HtmlTableBlock.java`
```java
package org.example.testrag.core.parser.model;

/**
 * 原始 HTML 表格 Block：MinerU 的版面解析产出 {@code <table>} 而非管道表，由 HtmlTableChunker 按行切分
 * <p>
 * 刻意不拆成 {@link TableBlock} 的 headers/rows：合并单元格、单元格内的换行与公式片段在展开成二维表时
 * 必然失真，保留原 HTML 让展示端自行渲染
 *
 * @param html 完整表格 HTML，以 {@code <table} 开头
 */
public record HtmlTableBlock(
        Provenance provenance,
        String html
) implements Block {
}
```

### 5.7 `core/parser/model/ImageBlock.java`
```java
package org.example.testrag.core.parser.model;

/**
 * 图片 Block：由 ImageChunker 渲染成 {@code ![caption](url)} 的 atomic chunk，图片链接被切碎会导致前端渲染失败
 *
 * @param description VLM 图生文结果，同时用于 embedding 检索与喂 LLM 答题，MinerU 等不产图生文的来源为 null
 */
public record ImageBlock(
        Provenance provenance,
        AssetRef asset,
        String caption,
        String altText,
        String description
) implements Block {

    /**
     * 不产图生文的来源（MinerU / Excel 等）用此形态，description 置空
     */
    public ImageBlock(Provenance provenance, AssetRef asset, String caption, String altText) {
        this(provenance, asset, caption, altText, null);
    }
}
```

### 5.8 `core/parser/model/CodeBlock.java`
```java
package org.example.testrag.core.parser.model;

/**
 * 代码块 Block：由 CodeChunker 产出 atomic chunk，代码切碎后不可用，故超预算也不切
 *
 * @param language 编程语言标识，可空
 */
public record CodeBlock(
        Provenance provenance,
        String language,
        String code
) implements Block {
}
```

### 5.9 `core/parser/model/AssetRef.java`
```java
package org.example.testrag.core.parser.model;

/**
 * 资产引用：指向对象存储中已上传的二进制资源（图片等），由解析器上传后构造，挂在 ImageBlock 上随块元数据落地
 *
 * @param publicUrl 浏览器可直连的公开预览 URL，形如 http://localhost:9000/testrag-assets/xxx.png（资产桶已开公共读）
 */
public record AssetRef(String publicUrl, String mime) {
}
```

### 5.10 `core/parser/model/Provenance.java`
```java
package org.example.testrag.core.parser.model;

/**
 * Block 来源信息，落进块元数据供排障时定位原始文档位置
 * <p>
 * sheetName 只作溯源标记、不参与向量文本：sheet 名由 Excel 解析器另产一个 HeadingBlock 走章节路径
 *
 * @param sourceFile 原始文件标识，文件 ID 或文件名
 * @param sheetName  Excel sheet 名，非 Excel 来源为 null
 */
public record Provenance(String sourceFile, String sheetName) {

    public static Provenance ofFile(String sourceFile) {
        return new Provenance(sourceFile, null);
    }

    public static Provenance ofExcelCell(String sourceFile, String sheetName) {
        return new Provenance(sourceFile, sheetName);
    }
}
```

### 5.11 `core/parser/model/ParsedDocument.java`
```java
package org.example.testrag.core.parser.model;

import java.util.List;
import java.util.Map;

/**
 * 解析器统一输出：有序 Block 列表 + 文档级元数据
 * <p>
 * 由 DocumentParser.parseStructured() 返回，作为解析阶段 → 分块阶段之间的契约
 *
 * @param blocks   有序 Block 列表（章节、段落、表格、图片等按文档原始顺序）
 * @param metadata 文档级元数据，如来源、页数、解析器、耗时等
 */
public record ParsedDocument(List<Block> blocks, Map<String, Object> metadata) {

    public static ParsedDocument of(List<Block> blocks) {
        return new ParsedDocument(blocks != null ? blocks : List.of(), Map.of());
    }

    public static ParsedDocument of(List<Block> blocks, Map<String, Object> metadata) {
        return new ParsedDocument(blocks != null ? blocks : List.of(), metadata != null ? metadata : Map.of());
    }
}
```

### 5.12 `core/parser/DocumentParser.java`
```java
package org.example.testrag.core.parser;

import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.knowledge.ingestion.ParseProfile;

import java.util.Map;
import java.util.Set;

/**
 * 文档解析器统一接口：核心是 {@link #parseStructured}，产出含 Block 列表的 {@link ParsedDocument}
 * <p>
 * 解析器通过 {@link #supportedMimeTypes()} 显式认领 (MIME × 档位)，由 {@code ParserRegistry}
 * 在启动期建表，键冲突即启动失败
 */
public interface DocumentParser {

    /**
     * 解析器类型标识，取值见 {@link ParserType}
     */
    String getParserType();

    /**
     * 结构化解析：产出有序的 Block 列表（章节、段落、表格、图片等），mimeType 与 options 可为空
     */
    ParsedDocument parseStructured(byte[] content, String mimeType, Map<String, Object> options);

    /**
     * 认领清单：档位 → 该档位下认领的 MIME 集合，不得为空
     * <p>
     * MIME 一律小写；支持 {@code type/*} 通配，精确键优先于通配键；未在请求档位注册时回落到全局
     * 兜底档 {@link ParseProfile#FAST}，故只在该档位有专属解析器时才需声明，如 Excel 的 FAST 档
     * 走 POI 快速 key-val、FIDELITY 档才交给 MinerU 做版面解析
     */
    Map<ParseProfile, Set<String>> supportedMimeTypes();
}
```

### 5.13 `core/parser/ParserType.java`
```java
package org.example.testrag.core.parser;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 文档解析器类型枚举
 */
@Getter
@RequiredArgsConstructor
public enum ParserType {

    /**
     * Tika 解析器（用于 Text 等基础格式）
     */
    TIKA("Tika"),

    /**
     * Markdown 解析器
     */
    MARKDOWN("Markdown"),

    /**
     * Apache POI Excel 解析器（合并单元格 / 多行表头 / 超链接）
     */
    EXCEL_POI("ExcelPoi"),

    /**
     * CSV 解析器（自动探测字符集 + RFC4180，产单张 key-val 表格）
     */
    CSV("Csv"),

    /**
     * MinerU SaaS 解析器（PDF / Word / PPT / Excel，含表格、图片、版面）
     */
    MINERU("MinerU"),

    /**
     * 图片解析器（PNG / JPG，VLM 图生文 + 原图入库）
     */
    IMAGE("Image");

    /**
     * 解析器类型名称
     */
    private final String type;
}
```

### 5.14 `ParseProfile` —— **无需新建（决策 A，零改动）**：`org.example.testrag.knowledge.ingestion.ParseProfile`

> 该枚举已存在于 testrag 且内容与蓝本**一字不差**（下方为现有内容，仅列出来供核对，**不新建、不修改、不移动**）。
> `core.parser` 侧只需 `import org.example.testrag.knowledge.ingestion.ParseProfile;`。

```java
package org.example.testrag.knowledge.ingestion;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/**
 * 解析档位：愿意付多少成本换多少保真度，与格式（由 MIME 唯一确定）是两个正交维度
 * <p>
 * 枚举名是引擎侧的词，不是给用户看的词：界面上这两档叫"规整表格 / 复杂表格"，
 * 那份文案由 IngestionSpecSchemaProvider 单点下发
 */
public enum ParseProfile {

    /**
     * 快速档：本地解析器优先，零外部成本；也是全局兜底档，请求档位无匹配时回落到它，仍无则显式报错
     */
    FAST("fast"),

    /**
     * 保真档：付出外部服务成本换版面还原度，如 Excel 走 MinerU 版面解析
     */
    FIDELITY("fidelity");

    private final String code;

    ParseProfile(String code) {
        this.code = code;
    }

    @JsonValue
    public String getCode() {
        return code;
    }

    public static ParseProfile defaultProfile() {
        return FAST;
    }

    /**
     * 宽松解析：空值回落默认档，无法识别的取值直接报错而非静默兜底
     */
    @JsonCreator
    public static ParseProfile from(String code) {
        if (code == null || code.isBlank()) {
            return defaultProfile();
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (ParseProfile profile : values()) {
            if (profile.code.equals(normalized)) {
                return profile;
            }
        }
        throw new IllegalArgumentException("未知解析档位：" + code);
    }
}
```

### 5.15 `core/parser/registry/ParserRegistry.java`
```java
package org.example.testrag.core.parser.registry;

import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.parser.DocumentParser;
import org.example.testrag.knowledge.ingestion.ParseProfile;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.Tika;
import org.apache.tika.mime.MimeTypes;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 解析器注册表：(MIME × 解析档位) → 解析器，启动期建表，同一键被两个解析器认领即启动失败
 * <p>
 * 查找顺序四档，全不命中显式报错，不静默兜底到某个通用解析器：
 * <pre>
 *   精确 + 请求档位 → 通配 + 请求档位 → 精确 + FAST → 通配 + FAST → 抛错
 * </pre>
 * FAST 是全局兜底档，解析器只需在有专属实现的档位显式声明
 */
@Slf4j
@Component
public class ParserRegistry {

    private static final String WILDCARD_SUFFIX = "/*";

    /**
     * 启动自检清单：对外声明支持的扩展名，每个都必须被某个解析器精确认领，缺一个启动即失败
     * <p>
     * 清单落在扩展名而非 MIME 上，因为 MIME 是探测器的产出，拿它校验它自己恒为真；漏认领一个
     * 没听说过的 MIME（Tika 把 {@code .md} 探成 {@code text/x-web-markdown}）只会静默落到通配兜底
     */
    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
            "pdf", "doc", "docx", "ppt", "pptx",
            "xls", "xlsx", "csv",
            "md", "markdown", "txt", "text",
            "html", "htm", "json", "xml", "rtf",
            "png", "jpg", "jpeg", "svg"
    );

    /**
     * 精确表：档位 → (全量 MIME → 解析器)
     */
    private final Map<ParseProfile, Map<String, DocumentParser>> exact = new EnumMap<>(ParseProfile.class);

    /**
     * 通配表：档位 → (MIME 大类前缀 → 解析器)，如 "text" → Tika
     */
    private final Map<ParseProfile, Map<String, DocumentParser>> wildcard = new EnumMap<>(ParseProfile.class);

    public ParserRegistry(List<DocumentParser> parsers) {
        for (DocumentParser parser : parsers) {
            Map<ParseProfile, Set<String>> claims = parser.supportedMimeTypes();
            if (claims == null || claims.isEmpty()) {
                throw new ServiceException("解析器未声明任何 (MIME × 档位) 认领：" + parser.getParserType());
            }
            claims.forEach((profile, mimeTypes) -> register(parser, profile, mimeTypes));
        }
    }

    private void register(DocumentParser parser, ParseProfile profile, Set<String> mimeTypes) {
        if (profile == null || mimeTypes == null || mimeTypes.isEmpty()) {
            throw new ServiceException("解析器认领清单存在空档位或空 MIME 集合：" + parser.getParserType());
        }
        for (String raw : mimeTypes) {
            if (!StringUtils.hasText(raw)) {
                throw new ServiceException("解析器认领了空 MIME：" + parser.getParserType());
            }
            String mime = raw.trim().toLowerCase(Locale.ROOT);
            boolean isWildcard = mime.endsWith(WILDCARD_SUFFIX);
            String key = isWildcard ? mime.substring(0, mime.length() - WILDCARD_SUFFIX.length()) : mime;
            Map<String, DocumentParser> table = (isWildcard ? wildcard : exact)
                    .computeIfAbsent(profile, k -> new HashMap<>());
            DocumentParser previous = table.put(key, parser);
            if (previous != null && previous != parser) {
                throw new ServiceException(String.format(
                        "解析器路由键冲突：档位=%s MIME=%s 同时被 %s 与 %s 认领，请显式区分",
                        profile.getCode(), raw, previous.getParserType(), parser.getParserType()));
            }
        }
    }

    @PostConstruct
    public void selfCheck() {
        MimeTypes mimeTypes = MimeTypes.getDefaultMimeTypes();
        Tika tika = new Tika(mimeTypes);
        Map<String, DocumentParser> exactFallback = exact.getOrDefault(ParseProfile.FAST, Map.of());
        List<String> unclaimed = new ArrayList<>();
        for (String extension : new TreeSet<>(SUPPORTED_EXTENSIONS)) {
            String mime = tika.detect("probe." + extension);
            if (!exactFallback.containsKey(mime)) {
                unclaimed.add("." + extension + " → " + mime);
            }
        }
        if (!unclaimed.isEmpty()) {
            throw new ServiceException("解析器注册表自检失败，以下扩展名探测出的 MIME 无人精确认领，"
                    + "只会落到通配兜底：" + String.join(", ", unclaimed));
        }
        // 非兜底档只认精确 MIME：通配认领没法枚举成具体格式，档位差异会对外不可见
        List<String> illegalWildcards = new ArrayList<>();
        wildcard.forEach((profile, table) -> {
            if (profile != ParseProfile.FAST) {
                table.keySet().forEach(prefix -> illegalWildcards.add(profile.getCode() + " → " + prefix + WILDCARD_SUFFIX));
            }
        });
        if (!illegalWildcards.isEmpty()) {
            throw new ServiceException("非兜底档只允许精确 MIME 认领，以下通配认领无法枚举成具体格式："
                    + String.join(", ", illegalWildcards));
        }
        log.info("解析器注册表就绪 精确键={} 通配键={} 自检扩展名={} 全部精确命中",
                countKeys(exact), countKeys(wildcard), SUPPORTED_EXTENSIONS.size());
    }

    /**
     * 按 (MIME × 档位) 查找解析器
     *
     * @param mimeType 真实 MIME，允许带 {@code ;charset=} 参数
     * @param profile  请求档位，为空按默认档
     */
    public Optional<DocumentParser> find(String mimeType, ParseProfile profile) {
        String mime = normalize(mimeType);
        if (mime == null) {
            return Optional.empty();
        }
        ParseProfile requested = profile == null ? ParseProfile.defaultProfile() : profile;
        DocumentParser hit = lookup(mime, requested);
        if (hit == null && requested != ParseProfile.FAST) {
            hit = lookup(mime, ParseProfile.FAST);
        }
        return Optional.ofNullable(hit);
    }

    /**
     * 按 (MIME × 档位) 查找解析器，认不出来就报错，不塞给某个通用解析器产出垃圾文本
     */
    public DocumentParser require(String mimeType, ParseProfile profile) {
        return find(mimeType, profile).orElseThrow(() -> new ClientException(
                "未找到 MIME [" + mimeType + "] 在档位 ["
                        + (profile == null ? ParseProfile.defaultProfile() : profile).getCode() + "] 下对应的解析器"));
    }

    /**
     * 档位真正有区别的 MIME：某个非兜底档命中的解析器 ≠ 兜底档命中的解析器
     * <p>
     * 供上层决定"解析档位"这个选项该不该给用户看：两档命中同一解析器时档位是空操作，
     * 因此算出来而不写死一份格式清单
     */
    public Set<String> profileSensitiveMimeTypes() {
        Set<String> sensitive = new TreeSet<>();
        for (ParseProfile profile : ParseProfile.values()) {
            if (profile == ParseProfile.FAST) {
                continue;
            }
            exact.getOrDefault(profile, Map.of()).forEach((mime, parser) -> {
                if (lookup(mime, ParseProfile.FAST) != parser) {
                    sensitive.add(mime);
                }
            });
        }
        return sensitive;
    }

    /**
     * 该 MIME 是否有任何档位可解析，供上传前置拦截使用
     */
    public boolean canParse(String mimeType) {
        String mime = normalize(mimeType);
        if (mime == null) {
            return false;
        }
        for (ParseProfile profile : ParseProfile.values()) {
            if (lookup(mime, profile) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * 单档位查找：精确键优先于通配键
     */
    private DocumentParser lookup(String mime, ParseProfile profile) {
        DocumentParser hit = exact.getOrDefault(profile, Map.of()).get(mime);
        if (hit != null) {
            return hit;
        }
        int slash = mime.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        return wildcard.getOrDefault(profile, Map.of()).get(mime.substring(0, slash));
    }

    private static String normalize(String mimeType) {
        if (!StringUtils.hasText(mimeType)) {
            return null;
        }
        String normalized = mimeType.trim().toLowerCase(Locale.ROOT);
        int semicolon = normalized.indexOf(';');
        if (semicolon >= 0) {
            normalized = normalized.substring(0, semicolon).trim();
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private static int countKeys(Map<ParseProfile, Map<String, DocumentParser>> table) {
        return table.values().stream().mapToInt(Map::size).sum();
    }
}
```

### 5.16 `core/parser/mime/MimeTypeDetector.java`
```java
package org.example.testrag.core.parser.mime;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.apache.tika.Tika;

/**
 * MIME 探测器：字节语义的唯一权威源，产出只服务解析路由，不参与展示
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MimeTypeDetector {

    private static final Tika TIKA = new Tika();

    /**
     * 按字节 + 文件名探测 MIME，文件名可为空，字节为空返回 null
     */
    public static String detect(byte[] bytes, String fileName) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        if (fileName == null) {
            return TIKA.detect(bytes);
        }
        return TIKA.detect(bytes, fileName);
    }
}
```

### 5.17 `core/parser/TextCleanupUtil.java`
```java
package org.example.testrag.core.parser;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 文档解析后的文本规范化
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TextCleanupUtil {

    /**
     * 依次剥 BOM、去行尾空格与制表符、连续三个以上空行压成两个、去首尾空白
     */
    public static String cleanup(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }

        return text
                .replace("\uFEFF", "")
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }
}
```

### 5.18 `core/parser/BlockTextRenderer.java`
```java
package org.example.testrag.core.parser;

import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.CodeBlock;
import org.example.testrag.core.parser.model.HeadingBlock;
import org.example.testrag.core.parser.model.HtmlTableBlock;
import org.example.testrag.core.parser.model.ImageBlock;
import org.example.testrag.core.parser.model.ListBlock;
import org.example.testrag.core.parser.model.ParagraphBlock;
import org.example.testrag.core.parser.model.TableBlock;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Block 列表 → 纯文本渲染器
 * <p>
 * 把 {@link org.example.testrag.core.parser.model.ParsedDocument} 的 Block 列表渲染为纯文本，
 * 供 PIPELINE 链路（ParserNode rawText 兼容）与 CHUNK 链路（分块输入）共用同一份实现
 * <p>
 * 简单实现：拼接各 Block 的可读文本表示。完整 markdown 渲染由 Chunker 在 BlockAware 路径完成
 */
@NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class BlockTextRenderer {

    /**
     * 把 Block 列表渲染为纯文本
     *
     * @param blocks 有序 Block 列表，为 null 时返回空串
     * @return 渲染后的纯文本
     */
    public static String render(List<Block> blocks) {
        if (blocks == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Block b : blocks) {
            if (b instanceof HeadingBlock h) {
                sb.append("#".repeat(Math.max(1, h.level())))
                        .append(' ').append(h.text() == null ? "" : h.text()).append("\n\n");
            } else if (b instanceof ParagraphBlock p) {
                sb.append(p.text() == null ? "" : p.text()).append("\n\n");
            } else if (b instanceof TableBlock t) {
                if (t.headers() != null) {
                    sb.append(String.join(" | ", t.headers())).append('\n');
                }
                if (t.rows() != null) {
                    for (List<String> row : t.rows()) {
                        sb.append(String.join(" | ", row)).append('\n');
                    }
                }
                sb.append('\n');
            } else if (b instanceof HtmlTableBlock t) {
                sb.append(t.html() == null ? "" : t.html()).append("\n\n");
            } else if (b instanceof ImageBlock i) {
                // 描述在前、图片 markdown 在后（与 ImageChunker 一致）：图生文描述是唯一可检索文本，
                // 整篇/legacy 等拍平路径若只渲染 ![](url) 会把描述丢掉，导致永远召回不到
                if (i.description() != null && !i.description().isBlank()) {
                    sb.append(i.description().strip()).append("\n\n");
                }
                sb.append("![")
                        .append(i.caption() == null ? "" : i.caption()).append("](")
                        .append(i.asset() == null ? "" : i.asset().publicUrl()).append(")\n\n");
            } else if (b instanceof CodeBlock c) {
                sb.append("```").append(c.language() == null ? "" : c.language())
                        .append('\n').append(c.code() == null ? "" : c.code()).append("\n```\n\n");
            } else if (b instanceof ListBlock l) {
                if (l.items() != null) {
                    for (int idx = 0; idx < l.items().size(); idx++) {
                        sb.append(l.ordered() ? (idx + 1) + ". " : "- ")
                                .append(l.items().get(idx)).append('\n');
                    }
                    sb.append('\n');
                }
            }
        }
        return sb.toString().trim();
    }
}
```

---

## 6. pom.xml 变更（6.1f）

现状（已确认）：`tika.version=3.2.3` + `tika-bom` 已在 `dependencyManagement`；`commonmark 0.22.0` + `commonmark-ext-gfm-tables` 已引入；
`batik-transcoder`/`batik-codec 1.18` 已引入；`okhttp`、`redisson` 已引入；**当前只接了 `tika-core`，且无 POI**。

需改：
1. **把 `tika-core` 升级为 `tika-parsers-standard-package`**（`TikaDocumentParser.parseToString` 需要完整解析器包；
   `tika-core` 只有探测能力，`parseToString` 会缺 parser 实现）。

   **建议保留 tika-core 的同时追加**（更稳妥）：
   ```xml
   <!-- 已有：org.apache.tika:tika-core -->
   <dependency>
       <groupId>org.apache.tika</groupId>
       <artifactId>tika-parsers-standard-package</artifactId>
   </dependency>
   ```
   版本由 `tika-bom` 统一管理，不写 version。
2. **新增 Apache POI**（`ExcelDocumentParser` 直接 import `org.apache.poi.ss.usermodel.*`）：
   ```xml
   <properties>
       ...
       <poi.version>5.3.0</poi.version>
   </properties>

   <dependencies>
       ...
       <dependency>
           <groupId>org.apache.poi</groupId>
           <artifactId>poi-ooxml</artifactId>
           <version>${poi.version}</version>
       </dependency>
   </dependencies>
   ```
   > `tika-parsers-standard-package` 会传递引入 POI；显式声明是为了「直接使用」的可读性与可钉版本。若出现版本冲突，以显式声明的 `poi.version` 为准。
3. `commonmark`、`batik`、`okhttp` 均已具备，**无需新增**（供 6.1b / 6.1e / 6.1d 使用）。
4. **VLM（6.1e）无需新增依赖**：`okhttp`（HTTP）与 Jackson `ObjectMapper`（spring-boot-starter-web 自带）均已具备。

---

## 7. application.yml 变更（6.1f）

```yaml
rag:
  image-parse:
    # 图生文引导提示词：要求 VLM 输出中文描述 + 图中文字 OCR
    description-prompt: 请用中文详细描述这张图片的内容；若图中包含文字，请逐字识别并完整列出（OCR）。先给出整体内容描述，再用"图中文字："另起一段列出识别到的所有文字。
    max-output-tokens: 1024
    embedded-describe-enabled: true

mineru:
  api-url: https://mineru.net/api/v4
  api-key: ${MINERU_API_KEY:}
  poll-interval-seconds: 5
  timeout-seconds: 300
  enable-table: true
  enable-formula: true
  # 注意：yaml 键为 ocr（非 is-ocr），Spring 依据 setter setOcr 识别
  ocr: false
  language: ch
  concurrency-limit: 16
  semaphore-name: testrag:mineru:parse
  max-wait-seconds: 30
  lease-seconds: 900

ai:
  # 已有：ai.providers.siliconflow（url / api-key / endpoints.chat / endpoints.embedding）——无需改动
  vlm:
    # 图生文（图片解析）所用 VL 模型；提供方凭证复用 ai.providers.siliconflow
    model: Qwen/Qwen2.5-VL-32B-Instruct
```
> `mineru.api-key` 未配置时应用仍可启动；仅在真正解析 PDF/Office 且走保真档时报错——属**配置未就绪的诚实边界**。
> `ai.vlm.model` 同理：provider 的 `api-key` 为空时仅运行期报错，不影响启动。

---

## 8. `IngestionSpecSchemaProvider` 改造（6.1f，消解既有 TODO）

当前 testrag 版本**硬编码** `PROFILE_SENSITIVE_EXTENSIONS = List.of("csv","xls","xlsx")` 并注明
「TODO 等 ParserRegistry 就绪后换回推导」。改造为蓝本实现：

1. 注入 `ParserRegistry parserRegistry`（`@RequiredArgsConstructor` 已具备则只需加字段）。
2. 删除硬编码常量。
3. 新增 `@PostConstruct` 自检（蓝本 `checkProfileCopyCoversAllSensitiveFormats`）：
   `parserRegistry.profileSensitiveMimeTypes().stream().filter(mime -> !DisplayType.of(null, mime).isTabular())` 非空即抛
   `ServiceException("档位文案只覆盖表格类，以下 MIME 已认领非兜底档却不是表格，文案需跟着改：" + ...)`。
4. `describe()` 中派生扩展名：
   ```java
   List<String> profileExtensions = parserRegistry.profileSensitiveMimeTypes().stream()
           .map(mime -> DisplayType.of(null, mime))
           .filter(type -> type != DisplayType.OTHER)
           .flatMap(type -> type.extensions().stream())
           .distinct()
           .sorted()
           .toList();
   ```
   并把 `new IngestionSpecSchemaVO(..., PROFILE_SENSITIVE_EXTENSIONS, ...)` 改为传入 `profileExtensions`。
5. import 调整为 `org.example.testrag.core.parser.registry.ParserRegistry`、`org.example.testrag.rag.util.DisplayType`；
   `ParseProfile` 与 `ChunkBudget` **保持现状不变**（仍取 `org.example.testrag.knowledge.ingestion.ParseProfile` / `...ingestion.ChunkBudget`，见 §2.1 D1=A）。

> **待核对**：testrag 的 `rag/util/DisplayType` 是否具备 `of(String, String)` / `isTabular()` / `extensions()`
> （蓝本具备）。若缺 `isTabular()`，需一并补上（属 6.1f 范围内的对齐项）。

---

## 9. 验收与自测

1. **编译**：`mvn -q -DskipTests compile` 通过（6.1e 之后所有文件齐备）。
2. **启动自检**：启动应用，日志必须出现
   `解析器注册表就绪 精确键=... 通配键=... 自检扩展名=21 全部精确命中`。
   - 若报「以下扩展名探测出的 MIME 无人精确认领」→ 对应解析器（MinerU / Image）未落地或 MIME 写错。
   - 若报「档位文案只覆盖表格类」→ `profileSensitiveMimeTypes()` 里出现了非表格 MIME。
3. **路由单测**（临时 `main` 或 `@SpringBootTest`，验完即删）：
   - `require("application/pdf", FAST)` → MinerU；`require("text/csv", FAST)` → CSV；`require("text/markdown", FIDELITY)` → 回落到 Markdown（FAST）。
   - `require("application/vnd.ms-excel", FAST)` → Excel(POI)；`require("application/vnd.ms-excel", FIDELITY)` → MinerU。
   - `require("application/octet-stream", null)` → 抛 `ClientException`。
   - `profileSensitiveMimeTypes()` == `{xlsx, application/vnd.ms-excel}`（两个表格 MIME）。
4. **解析冒烟**：用 `.md`/`.csv`/`.xlsx` 字节直接调 `parseStructured`，确认产出 Block 类型与顺序符合预期
   （xlsx 每 sheet：`HeadingBlock(1)` + `TableBlock`）。
5. **schema 接口**：`GET .../ingestion-spec-schema` 返回的 `profileSensitiveExtensions` == `["xls","xlsx"]`
   （由 `DisplayType` 展开，注意 csv 是否也在内，以实际 `DisplayType.of(null,"text/csv")` 结果为准）。
6. **回归**：已实现的页面2 接口（upload/preview/file/search/chunk-logs 等）不受影响。
7. **图生文（6.1e）**：配好 `SILICONFLOW_API_KEY` 后，用一张 `png` 字节调 `ImageDocumentParser.parseStructured`，
   确认 `ImageBlock.description` 为中文描述且含「图中文字：」段，且原图已上传资产桶（`asset.publicUrl` 可直连）；
   未配 key 时抛 `ServiceException("VLM 未配置：...")`（配置未就绪的诚实边界，不影响启动）。

---

## 10. 需审批的决策点

| # | 决策 | 选项 | 默认 |
|---|---|---|---|
| D1 | `ParseProfile` 归属 | **A**：保留 `knowledge.ingestion`，core 反向依赖（零改动） / B：迁入 `core.parser.registry`（层次更齐，但需改两处 import） | **已确认：A** |
| D2 | `MinerU`（6.1d） | **全量落地 9 文件**（代码自包含，仅需 `MINERU_API_KEY`；未配 key 时运行期报错） / 暂不做 | **已确认：全量落地** |
| D3 | `Image`（6.1e） | **接 SiliconFlow VL 模型（真实现）**：`VlmService` + `SiliconFlowVlmService`，复用 `ai.providers.siliconflow` / 桩 | **已确认：真实现** |
| D4 | `ChunkBudget` 归属 | **本阶段不动**（6.2 再定） / 同步迁入 `core.chunk.model` | **不动** |

> D2/D3 若选择「暂不做」，则 `ParserRegistry.selfCheck()` **必然启动失败**，需再决定是否临时裁剪 `SUPPORTED_EXTENSIONS`（**不推荐，破坏一比一**）。
> 故默认建议：**6.1d 与 6.1e 一并落地**，自检方可通过。
>
> **裁决现状（本轮已全部确定，无待决项）**：**D1 = A**（`ParseProfile` 零改动）、**D2 = 全量落地**、
> **D3 = 接 SiliconFlow VL 真实现**、**D4 = 不动**（`ChunkBudget` 留待 6.2）。
