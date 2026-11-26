# Tasks：页面3 Chunk 管理（功能 18–23）

关联 Spec：`knowledge_base_page3_chunk_spec.md`。交付物：`knowledge_base_page3_chunk_prompt.md`（已产出）。
说明：本阶段约定「只出提示词、不由 Agent 改 testrag 源码」，故下列任务在**提示词内以自包含源码 + 分批次指令交付**即视为完成；T15/T16 为**用户将提示词落地到 testrag 后**执行的验收步骤，其步骤与断言已内联至提示词 §6。

- [x] T1 批次 A - DDL `resources/db/t_knowledge_chunk.sql`（提示词 §4-1）
- [x] T2 批次 A - `KnowledgeChunkDO`（提示词 §4-2）
- [x] T3 批次 A - `KnowledgeChunkMapper`（提示词 §4-3）
- [x] T4 批次 A - `knowledge/support/VectorTargetResolver`（提示词 §4-4，补件 D2）
- [x] T5 批次 A - `rag/infra/token/TokenCounterService`（提示词 §4-5，补件 D3）
- [x] T6 批次 A - `rag/infra/token/HeuristicTokenCounterService`（提示词 §4-6，补件 D3）
- [x] T7 批次 B - `KnowledgeChunkVO`（提示词 §4-7）
- [x] T8 批次 B - `KnowledgeChunkCreateRequest`（提示词 §4-8）
- [x] T9 批次 B - `KnowledgeChunkUpdateRequest`（提示词 §4-9）
- [x] T10 批次 B - `KnowledgeChunkPageRequest`（提示词 §4-10）
- [x] T11 批次 B - `KnowledgeChunkBatchRequest`（提示词 §4-11）
- [x] T12 批次 C - `KnowledgeChunkService` 8 方法接口（提示词 §4-12）
- [x] T13 批次 C - `KnowledgeChunkServiceImpl`（提示词 §4-13，去审计+保留控制流）
- [x] T14 批次 D - `KnowledgeChunkController` 6 端点（提示词 §4-14）
- [x] T15 验收 - 编译命令与批次顺序（提示词 §6-1/§3）
- [x] T16 验收 - 建表 + 6 端点 curl 冒烟 + 向量存在性断言（提示词 §6-2~§6-5）
