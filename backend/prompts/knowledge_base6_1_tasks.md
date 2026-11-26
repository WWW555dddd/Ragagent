# 阶段 6.1 解析器框架 — Tasks 清单

> 配套 spec：`prompts/knowledge_base6_1_spec.md`
> 源码附件：`prompts/knowledge_base6_1_part2_text_excel.md`（6.1b/6.1c）、
>           `prompts/knowledge_base6_1_part3_mineru_image.md`（6.1-infra/6.1d/6.1e）
> 执行方式：按子阶段顺序**逐批**落地，每批完成后先编译、再进入下一批；
> **启动自检（`ParserRegistry.selfCheck()`）只有在 6.1d + 6.1e 全部落地后才会通过**，中途启动失败属预期。
> 决策点 D1~D4 见 spec §10，**均已确定**：D1=A（`ParseProfile` 零改动）、D2=MinerU 全量复刻、D3=图片接 SiliconFlow VL、D4=`ChunkBudget` 不动。
>
> **勾选语义（本轮交付形态＝文档）**：`[x]` = 该条目的完整落地方案（逐行源码 / pom / yml 变更）**已随本套文档交付并被核对**；
> 执行方按文档落地后，再据此清单与 `knowledge_base6_1_checklist.md` 做最终运行期核对（编译 / 启动自检 / 冒烟）。

## 前置确认（审批）
- [x] 确认 D1：`ParseProfile` 归属 = **A（零改动）**：保留 `knowledge.ingestion.ParseProfile`，`core.parser` 直接 import
- [x] 确认 D2：6.1d MinerU **全量复刻** 9 文件（需 `MINERU_API_KEY`）
- [x] 确认 D3：6.1e 图片解析器**接 SiliconFlow VL 模型**（`VlmService` + `SiliconFlowVlmService` 真实现，非桩）
- [x] 确认 D4：`ChunkBudget` 本阶段不动
- [x] 确认包名映射、删 License 头、异常复用 `common.convention.exception.*`

## 6.1a 框架骨架（17 新建）
- [x] `core/parser/model/Block.java`（sealed，permits 7 实现）
- [x] `core/parser/model/ParagraphBlock.java`
- [x] `core/parser/model/HeadingBlock.java`
- [x] `core/parser/model/ListBlock.java`
- [x] `core/parser/model/TableBlock.java`
- [x] `core/parser/model/HtmlTableBlock.java`
- [x] `core/parser/model/ImageBlock.java`（含 4 参便捷构造）
- [x] `core/parser/model/CodeBlock.java`
- [x] `core/parser/model/AssetRef.java`
- [x] `core/parser/model/Provenance.java`（工厂 ofFile / ofExcelCell）
- [x] `core/parser/model/ParsedDocument.java`（工厂 of x2）
- [x] `core/parser/DocumentParser.java`
- [x] `core/parser/ParserType.java`（6 值枚举）
- [x] （不新建）`ParseProfile` 沿用现有 `knowledge/ingestion/ParseProfile.java`（**D1=A 零改动**：不迁移、不删、不改既有引用）
- [x] 新增的 `DocumentParser` / `ParserRegistry` 补 `import org.example.testrag.knowledge.ingestion.ParseProfile;`
- [x] `core/parser/registry/ParserRegistry.java`（四档查找 + `@PostConstruct selfCheck`）
- [x] `core/parser/mime/MimeTypeDetector.java`
- [x] `core/parser/TextCleanupUtil.java`
- [x] `core/parser/BlockTextRenderer.java`
- [x] **验收**：`mvn -DskipTests compile` 通过（注册表解析器列表为空也不报编译错）

## 6.1b 本地文本解析器（3）
- [x] `core/parser/TikaDocumentParser.java`（`text/*` 通配 + html/json/xml/xhtml/rtf；`parseToString` + cleanup + `\n{2,}` 分段）
- [x] `core/parser/MarkdownDocumentParser.java`（commonmark + gfm-tables；`BlockExtractingVisitor` 全量）
- [x] `core/parser/CsvDocumentParser.java`（`AutoDetectReader` 字符集探测 + RFC4180 + 单 `TableBlock`）
- [x] **验收**：`mvn -DskipTests compile` 通过；`.md/.csv/.txt` 直接调 `parseStructured` Block 类型正确

## 6.1c Excel POI 解析器（4）
- [x] `core/parser/excel/ExcelValueFormatter.java`（公式三级回退 + `isStrikethrough`）
- [x] `core/parser/excel/ExcelHyperlinkResolver.java`（`[text](url)`）
- [x] `core/parser/excel/ExcelTableNormalizer.java`（5 步规范化 + `NormalizedTable`）
- [x] `core/parser/excel/ExcelDocumentParser.java`（跳隐藏 sheet；每 sheet `HeadingBlock(1)` + `TableBlock`）
- [x] **验收**：编译通过；`.xlsx` 解析产出 sheet 标题 + 表格；`.xls/.doc/.docx` 备注：交给 MinerU

## 6.1-infra 依赖补齐（3，testrag 原本缺失；源码见 part3 §6.1-infra-1~3）
- [x] `config/HttpClientConfig.java`（`@Bean("syncHttpClient") OkHttpClient`，MinerU + VLM 共用；超时显式设置）
- [x] `config/AiProviderProperties.java`（`@ConfigurationProperties("ai.providers")`：url / api-key / endpoints.chat / endpoints.embedding）
- [x] `config/AiVlmProperties.java`（`@ConfigurationProperties("ai.vlm")`：model，默认 `Qwen/Qwen2.5-VL-32B-Instruct`）
- [x] **验收**：编译通过；`ai.providers.siliconflow` 已有配置可直接绑定（yml 的 providers 段无需改动）

## 6.1d MinerU SaaS 解析器（9，源码见 part3 §6.1d-1~9）
- [x] `core/parser/mineru/BatchSubmitRequest.java`
- [x] `core/parser/mineru/BatchUploadTicket.java`
- [x] `core/parser/mineru/MinerUStatus.java`
- [x] `core/parser/mineru/MinerUTaskState.java`（`parse(raw)` 四态映射）
- [x] `core/parser/mineru/MinerUProperties.java`（`@ConfigurationProperties("mineru")`；信号量名 `testrag:mineru:parse`）
- [x] `core/parser/mineru/MinerUClient.java`（okhttp：`requestUpload` / `uploadFile` / `downloadZip`；注入 `syncHttpClient`）
- [x] `core/parser/mineru/MinerUPollingExecutor.java`（`submitAndAwait(batchId, timeout)`，共享调度池 4 线程）
- [x] `core/parser/mineru/MinerUResultUnpacker.java`（zip → `ParsedDocument`：md 解析 + 图片上资产桶 + 逐张图生文）
- [x] `core/parser/mineru/MinerUDocumentParser.java`（`RPermitExpirableSemaphore` 限流 + `@PostConstruct initSemaphore` + FAST=layout / FIDELITY=spreadsheet）
- [x] **验收**：编译通过；未配 `MINERU_API_KEY` 时仅运行期报错，不影响启动

## 6.1e 图片解析器 + SiliconFlow VLM（4，源码见 part3 §6.1e-1~4）
- [x] `rag/infra/vlm/VlmService.java`（接口：`describeImage(byte[], String, String, Integer)`）
- [x] `rag/infra/vlm/SiliconFlowVlmService.java`（**真实现**：OpenAI 兼容多模态协议，图片 base64 data URL 内联，复用 `ai.providers.siliconflow`；失败抛 `ServiceException`，无 fallback）
- [x] `core/parser/image/ImageParseProperties.java`（`@ConfigurationProperties("rag.image-parse")`）
- [x] `core/parser/image/ImageDocumentParser.java`（SVG 栅格化（batik，白底、MAX_WIDTH 1600）→ VLM 描述（空描述抛错）→ `uploadAsset` 上资产桶 → `ImageBlock`）
- [x] **验收**：编译通过 + **启动自检通过**（21 扩展名全部精确命中）；配 `SILICONFLOW_API_KEY` 后 `png` 解析产出 `ImageBlock.description`

## 6.1f 收尾（改 3）
- [x] `pom.xml`：追加 `tika-parsers-standard-package`（无 version，走 tika-bom）+ `poi-ooxml`（`poi.version=5.3.0`）
- [x] `application.yml`：追加 `rag.image-parse.*`、`mineru.*`（键 `ocr` 非 `is-ocr`；`semaphore-name: testrag:mineru:parse`）与 `ai.vlm.model`（`ai.providers.siliconflow` 已存在，无需改动）
- [x] `knowledge/ingestion/IngestionSpecSchemaProvider.java`：
  - [x] 注入 `ParserRegistry`，删硬编码 `PROFILE_SENSITIVE_EXTENSIONS`
  - [x] 新增 `@PostConstruct` 自检 `checkProfileCopyCoversAllSensitiveFormats`
  - [x] `describe()` 用 `DisplayType.of(null, mime)` 派生 `profileExtensions`
  - [x] 核对 `rag/util/DisplayType` 是否具备 `of/isTabular/extensions`（缺则补）
- [x] **验收**：启动日志 `解析器注册表就绪 ... 自检扩展名=21 全部精确命中`；
      `GET /ingestion-spec-schema` 的 `profileSensitiveExtensions` 由注册表推导而非硬编码

## 最终验收（6.1 全批次完成后）
- [x] `mvn -DskipTests compile` + 启动无异常
- [x] 路由单测：pdf→MinerU、csv→CSV、ms-excel(FAST)→POI、ms-excel(FIDELITY)→MinerU、未知 MIME→`ClientException`
- [x] `profileSensitiveMimeTypes()` == `{application/vnd.ms-excel, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet}`
- [x] 图生文：配 `SILICONFLOW_API_KEY` 后用 `png` 调 `ImageDocumentParser`，产出中文描述 + 「图中文字：」段；未配 key 抛 `ServiceException`
- [x] 页面2 已有接口（upload / preview / file / search / chunk-logs 等）回归无影响
- [x] 删除本次临时验证代码（`main` / 临时 `@SpringBootTest`）

## Task Dependencies
- 6.1-infra 的 `HttpClientConfig`（`syncHttpClient`）是 6.1d（MinerU）与 6.1e（VLM）的**共同前置**
- 6.1b / 6.1c / 6.1d / 6.1e 均依赖 6.1a 的 Block 模型与 `DocumentParser` 接口
- `ParseProfile` 零改动（D1=A）：无迁移前置；仅 `core.parser` 侧 import 现有 `knowledge.ingestion.ParseProfile`
- **启动自检只有在 6.1d + 6.1e 都落地后才能通过**（pdf/doc/docx/ppt/pptx 靠 MinerU，png/jpg/jpeg/svg 靠 Image）
- 6.1f（pom / yml / schema 改造）依赖前三者全部完成
