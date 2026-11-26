# 阶段 6.1 解析器框架 — Checklist（验收核对）

> 配套：`prompts/knowledge_base6_1_spec.md`（§9 验收）、`prompts/knowledge_base6_1_tasks.md`
> 用法：逐项核对，通过即勾选；不通过则在 `tasks.md` 追加修复任务并重跑。
> **本轮勾选语义（交付形态＝文档）**：各项按「本套文档已完整给出对应契约 / 逐行源码」核对通过；
> 运行期项（编译 / 启动自检 / 冒烟，F6~F7 与全组 G）保持未勾选，由执行方按文档落地源码后复跑确认。

## A. 文档与契约一致性
- [x] spec §3 文件清单与实际新增文件逐一对应（6.1a 17 新建 + §5.14 ParseProfile 不新建 / 6.1b 3 / 6.1c 4 / 6.1-infra 3 / 6.1d 9 / 6.1e 4；spec §5 共 18 节，part2 共 7 节，part3 共 16 节，逐一核对一致）
- [x] 6.1b/6.1c 源码全文见 `knowledge_base6_1_part2_text_excel.md`；6.1-infra/6.1d/6.1e 见 `knowledge_base6_1_part3_mineru_image.md`
- [x] 全部文件包名为 `org.example.testrag.*`（23 处 package 声明逐一核对），License 头已删除（全文无 `Licensed to the Apache`）
- [x] 异常统一复用 `common.convention.exception.ClientException` / `ServiceException`
- [x] 无任何 `@LogRecord` / `bizChangeLogContext` 残留（仅 spec §0 与本清单作为「禁用规则」文字出现）

## B. 框架骨架（6.1a）
- [x] `Block` 为 `sealed interface`，`permits` 恰为 7 个实现，全为 `record`，无序列化注解
- [x] `DocumentParser` 三方法签名与 spec §4.2 一致（`getParserType` / `parseStructured` / `supportedMimeTypes`）
- [x] `ParserType` 为 6 值枚举（TIKA / MARKDOWN / EXCEL_POI / CSV / MINERU / IMAGE）
- [x] `ParserRegistry` 四档查找顺序为「精确+请求档 → 通配+请求档 → 精确+FAST → 通配+FAST → 抛错」
- [x] 同一 `(档位, MIME)` 被两个解析器认领时抛 `ServiceException`（键冲突）
- [x] `selfCheck()` 校验 `SUPPORTED_EXTENSIONS` 21 项全被 FAST 精确认领，非 FAST 档无通配认领
- [x] `MimeTypeDetector` / `TextCleanupUtil` / `BlockTextRenderer` 行为与 spec §4.5 一致（ImageBlock 先 description 后 `![](url)`）
- [x] `ParseProfile` 保持原位零改动（**D1=A**）：`core.parser` 侧直接 `import org.example.testrag.knowledge.ingestion.ParseProfile`，既有 `knowledge/ingestion` 三文件不改动（part2 4 处、part3 2 处 import 已全部核对）

## C. 本地文本与 Excel（6.1b / 6.1c）
- [x] `TikaDocumentParser` 认领 `text/*` 通配 + html/json/xml/xhtml/rtf，`parseToString` + `TextCleanupUtil` + `\n{2,}` 分段
- [x] `MarkdownDocumentParser` 基于 commonmark + gfm-tables，产 Heading/Paragraph/List/Table/HtmlTable/Image/Code
- [x] `CsvDocumentParser` 用 `AutoDetectReader` 探测字符集 + RFC4180，产单个 `TableBlock`
- [x] `ExcelDocumentParser` 跳过隐藏 / 极隐藏 sheet；每个非空 sheet 产 `HeadingBlock(level=1, sheetName)` + `TableBlock`
- [x] `ExcelTableNormalizer` 五步：readGrid → expandMergedRegions → selectNonEmptyColumns → flattenHeaders（`|` 拼接）→ collectDataRows（跳全空行）
- [x] `ExcelValueFormatter` 公式三级回退 + 删除线 `~~值~~`；`ExcelHyperlinkResolver` 产 `[text](url)`

## D. MinerU（6.1d）
- [x] 9 文件齐备（part3 §6.1d-1~9），`MinerUProperties` 绑定前缀为 `mineru`，信号量为 `testrag:mineru:parse`
- [x] `MinerUDocumentParser` 走「requestUpload → PUT 上传 → submitAndAwait 轮询 → downloadZip → unpack」
- [x] 限流用 `RPermitExpirableSemaphore`，`@PostConstruct initSemaphore()` 设 `concurrencyLimit`，`finally` 中 `tryRelease`
- [x] FAST 档 = layout，FIDELITY 档 = spreadsheet；metadata 注入 `parser` / `mimeType` / `minerU.batchId` / `minerU.zipUrl`
- [x] zip 内图片上传资产桶换取公开 URL 后改写 markdown 图片地址；内嵌图逐张图生文，单张失败只记日志不中断
- [x] 未配 `MINERU_API_KEY` 时应用仍可启动，仅运行期报错

## E. 图片解析器 + VLM（6.1e）
- [x] `VlmService` 方法签名 `describeImage(byte[], String, String, Integer)`
- [x] `SiliconFlowVlmService` 为 `@Service` 真实现：凭证取 `ai.providers.siliconflow`，模型取 `ai.vlm.model`
- [x] 请求体 `content = [{type:text},{type:image_url,image_url:{url:data:<mime>;base64,...}}]`，抽取 `choices[0].message.content`
- [x] 失败抛 `ServiceException`（无 fallback / 无静默降级）
- [x] `ImageDocumentParser`：SVG 栅格化（batik 白底、MAX_WIDTH 1600）→ VLM 描述（空描述抛错）→ 上资产桶 → `ImageBlock`
- [x] `ImageParseProperties` 绑定 `rag.image-parse`；`config/HttpClientConfig` 提供 `@Bean("syncHttpClient")`

## F. 收尾与启动自检（6.1f）
- [x] spec §6 已给出 pom 变更：`tika-parsers-standard-package`（无 version，走 tika-bom）与 `poi-ooxml`（`poi.version=5.3.0`）
- [x] spec §7 已给出 yml 变更：`rag.image-parse.*`（键 `embedded-describe-enabled`）、`mineru.*`（键 `ocr`）、`ai.vlm.model`
- [x] spec §8 已给出 `IngestionSpecSchemaProvider` 注入 `ParserRegistry`、删除硬编码 `PROFILE_SENSITIVE_EXTENSIONS` 的改造
- [x] spec §8 已给出 `@PostConstruct checkProfileCopyCoversAllSensitiveFormats`（非表格类非兜底档 MIME 即抛）
- [x] spec §8 已给出 `describe()` 的 `profileExtensions` 由 `DisplayType.of(null, mime)` 派生
- [ ] 〔运行期，待落地后核对〕启动日志出现 `解析器注册表就绪 ... 自检扩展名=21 全部精确命中`
- [ ] 〔运行期，待落地后核对〕`mvn -DskipTests compile` 通过

## G. 路由与行为验证（全组为运行期项，待执行方落地源码后核对）
- [ ] `require("application/pdf", FAST)` → MinerU
- [ ] `require("text/csv", FAST)` → CSV；`require("text/markdown", FIDELITY)` → 回落 Markdown
- [ ] `require("application/vnd.ms-excel", FAST)` → Excel(POI)；同 MIME 在 FIDELITY → MinerU
- [ ] `require("application/octet-stream", null)` → 抛 `ClientException`
- [ ] `profileSensitiveMimeTypes()` == `{application/vnd.ms-excel, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet}`
- [ ] `.md` / `.csv` / `.xlsx` 解析冒烟通过（xlsx 每 sheet：`HeadingBlock(1)` + `TableBlock`）
- [ ] 图生文冒烟：配 `SILICONFLOW_API_KEY` 后 `png` 产出中文描述 + 「图中文字：」段；未配 key 抛 `ServiceException`
- [ ] 页面2 已有接口（upload / preview / file / search / chunk-logs 等）回归无影响
- [ ] 临时验证代码（`main` / 临时 `@SpringBootTest`）已删除

## 决策确认（已全部确定）
- [x] D1 `ParseProfile` 归属 = **A**：保留 `knowledge.ingestion` 原位，零改动
- [x] D2 `MinerU` = **全量复刻** 9 文件
- [x] D3 图片解析器 = **接 SiliconFlow VL 模型**（真实现）
- [x] D4 `ChunkBudget` = **本阶段不动**（6.2 再定）
