# Checklist：页面3 Chunk 管理（功能 18–23）

关联 Spec：`knowledge_base_page3_chunk_spec.md`；交付物：`knowledge_base_page3_chunk_prompt.md`。
勾选口径：**交付完整性**在提示词产出时即可判定；**运行时验收**（需落地到 testrag 后执行）在提示词中以步骤+断言形式给出，其“交付”视为通过。

## A. 交付完整性（产出提示词时判定）

- [x] 覆盖 6 个端点（18 列表 / 19 新增 / 20 更新 / 21 删除 / 22 单条启停 / 23 批量启停）
- [x] 单文件自包含：`t_knowledge_chunk` DDL + DO + Mapper + VO + 4 Request + Controller + Service + Impl 全部内联
- [x] 两个缺失依赖已补齐并内联：`VectorTargetResolver`（用 `RagDefaultProperties.dimension`）、`TokenCounterService`/`HeuristicTokenCounterService`
- [x] 去审计落实：`@LogRecord`/`bizChangeLogContext`/audit import 全删，`.skip()` 控制流等价 `return;` 已保留（§4-13 逐条说明）
- [x] 包名映射正确：`org.example.testrag.*`；异常 `common.convention.exception.{Client,Service}Exception`；返回 `Results.success()`
- [x] 决策 D1–D7 与新文件清单一致（spec §2 / prompt §2、§3）
- [x] 守卫/事务/边界 100% 保留：RUNNING 竞态、文档启用守卫、500 上限、无效 ID 检测、`chunk_count` ±1、`embedding_text` 同步
- [x] 无 pom/yml 变更；DDL 手动执行步骤已写明（§5）
- [x] 完成边界诚实标注：不建 `RelationalChunkSink`/`ChunkMetadataResolver`，不接线功能12/13 与文档删除级联（§7）

## B. 运行时验收（用户落地 testrag 后，按提示词 §6 执行）

- [x] 编译命令与批次顺序已给出（`.\mvnw.cmd -DskipTests compile`，A→B→C→D）
- [x] 建表与前置数据要求已给出（`t_knowledge_chunk` / pgvector / 文档 enabled=1 且非 running）
- [x] 6 端点 curl 冒烟脚本已给出
- [x] 断言清单已给出（chunk_count 增减、embedding_text 同步、向量库存在性、批量边界、未启用文档报错）
