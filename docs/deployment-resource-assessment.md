# TestRAG 部署资源评估清单

更新日期：2026-11-26

## 1. 结论

- **2 vCPU / 4 GiB**：只适合轻量演示，并且建议把数据库、Redis、RocketMQ、LightRAG、Neo4j 和对象存储外置。完整组件全部部署在同一台机器上会有明显 OOM 风险。
- **4 vCPU / 8 GiB / 100 GiB SSD**：单机部署的实用起步配置。适合个人展示、小团队内部使用和少量并发。
- **8 vCPU / 16 GiB / 200 GiB SSD**：完整自建 LightRAG、Neo4j、对象存储以及保留较高运行余量时更稳妥。
- 项目调用外部 AI 服务完成生成、Embedding、重排和图片理解，不需要在服务器上部署模型或 GPU。

以上资源区间是依据项目实际组件、默认配置和数据模型估算，尚未经过生产压测。

## 2. 技术与运行环境

| 项目 | 当前信息 |
| --- | --- |
| 后端 | Java 17、Spring Boot 3.5.7、Maven |
| MCP Server | Java 17、Spring Boot 3.5.7，独立 Java 进程 |
| 前端 | Vue 3、Vite 8；生产环境可构建为静态文件 |
| 主数据库 | PostgreSQL，要求安装 pgvector |
| 缓存与会话 | Redis；使用 Sa-Token、Redisson、Lettuce |
| 消息队列 | RocketMQ；用于文档异步入库和知识库资源清理 |
| 向量存储 | pgvector，向量维度 1536，COSINE，HNSW 索引 |
| 知识图谱 | LightRAG 负责抽取与查询；Neo4j 保存图数据 |
| 对象存储 | S3 兼容存储，本地配置示例使用 RustFS |
| 前端开发端口 | 5180；生产环境应由 Nginx 托管静态文件 |

注意：依赖管理中出现过 Milvus SDK，但当前实际配置为 `rag.vector.type=pg`，不需要部署 Milvus。

## 3. 运行组件与端口

| 组件 | 默认或示例端口 | 是否必须 | 网络建议 |
| --- | ---: | --- | --- |
| Nginx / 前端 | 80、443 | 生产必须 | 公网开放 |
| 后端 backend | 8090 | 必须 | 仅内网或本机 |
| MCP Server | 9099 | 使用 MCP 工具时必须 | 仅本机或内网 |
| PostgreSQL + pgvector | 5432；本地示例为 5433 | 必须 | 仅本机或内网 |
| Redis | 6379 | 必须 | 仅本机或内网 |
| RocketMQ NameServer | 9876 | 异步入库时必须 | 仅内网 |
| RocketMQ Broker | Broker 与 HA 端口 | 自建 MQ 时必须 | 仅内网 |
| LightRAG | 9621 | 启用图谱时必须 | 仅本机或内网 |
| Neo4j | 7474、7687 | LightRAG 使用 Neo4j 时必须 | 仅内网 |
| 对象存储 RustFS | 9100 | 使用本地 S3 存储时必须 | 公网访问需加代理和权限控制 |
| SiliconFlow | HTTPS 外网 | 必须 | 服务器主动访问 |
| MinerU | HTTPS 外网 | 使用保真解析时必须 | 服务器主动访问 |

生产环境通常只需对公网开放 `22`、`80`、`443`，其余端口不应暴露到公网。

## 4. 必需的外部配置项

- `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`
- `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD`
- `ROCKETMQ_NAME_SERVER`
- `S3_ENDPOINT`、`S3_ACCESS_KEY`、`S3_SECRET_KEY`、`S3_KB_BUCKET`、`S3_ASSET_BUCKET`
- `LIGHTRAG_BASE_URL`、`LIGHTRAG_API_KEY`
- `SILICONFLOW_API_KEY`
- `MINERU_API_KEY`
- `MCP_SERVER_URL`
- `SERVER_PORT`，默认 8090

本项目的本地配置文件中存在明文默认凭证。正式部署时必须使用环境变量或密钥管理服务覆盖，并轮换已有密码，不应直接上传 `application-local.yml`。

## 5. 各组件资源敏感度估算

以下数值为运行余量估算，不是实测值。

| 组件 | 建议内存预留 | 资源特点 |
| --- | ---: | --- |
| 操作系统 + Nginx + 监控 | 0.6–1.2 GiB | 基础开销 |
| 后端 Spring Boot | 1.0–2.0 GiB | JVM、线程池、文档解析和 BM25 排序 |
| MCP Server | 0.25–0.6 GiB | 独立 JVM，工具调用负载较低 |
| PostgreSQL + pgvector | 0.5–1.5 GiB | 向量索引、连接、WAL 和查询缓存 |
| Redis | 0.1–0.5 GiB | 会话、缓存、信号量 |
| RocketMQ | 1.0–3.0 GiB | JVM、页缓存、CommitLog 和消息堆积 |
| LightRAG | 0.8–2.0 GiB | Python 服务、图谱任务和请求缓冲 |
| Neo4j | 1.0–2.5 GiB | 图数据缓存、事务和 JVM |
| RustFS / 对象存储 | 0.25–0.8 GiB | 小流量下开销不高 |

组合估算：

- **精简模式**：图谱关闭、MCP 关闭、数据库和对象存储外置，应用机建议至少 2–4 GiB。
- **标准单机模式**：应用、PostgreSQL、Redis、RocketMQ、LightRAG、Neo4j、对象存储同时在本地，建议 8–12 GiB 起步。
- **完整自建并保留稳定余量**：建议 16 GiB，或者拆分应用节点和数据节点。

## 6. 项目默认并发与资源压力

- 文档上传限制：单文件最大 50 MiB，单请求最大 100 MiB。
- 文档分块线程池：核心线程数按 CPU 的一半计算，最大线程数不低于 4。
- 意图分类线程池：最大可达 CPU 核数乘 2，并限制在 16 以内。
- 三路召回线程池：最大可达 CPU 核数乘 2，并限制在 24 以内。
- RAG 默认配置：向量、BM25、图谱各召回 30 条，RRF 后保留 30 条，最终重排 5 条。
- MinerU 并发默认上限为 16，许可租期为 900 秒；低配置服务器应将 `MINERU_CONCURRENCY_LIMIT` 调低。
- 定时任务每 10 秒扫描一次，单批最多处理 20 个任务，使用数据库租约锁和心跳续约。

大部分生成、Embedding、重排和图谱抽取任务都依赖外部 HTTP 服务，因此 CPU 主要用于文档解析、BM25 计算、JSON 序列化和请求协调。2 vCPU 能满足低频请求，但同时入库多个文档时容易成为瓶颈。

## 7. BM25 的内存风险

当前 BM25 实现会查询指定知识库内的**全部向量块文本**，再在 Java 应用内计算排名。它不是数据库侧的全文检索，也没有先限制候选集。

影响：

- 知识库文本越大，单次问答消耗的 Java 内存和 CPU 越高。
- 多个用户同时提问时，内存峰值可能叠加。
- 这是低配服务器最重要的应用层内存风险。

如果预计知识库达到较大规模，应优先改为 PostgreSQL 全文索引、Elasticsearch 或 OpenSearch，再考虑增加服务器配置。

## 8. 磁盘容量评估

### 8.1 向量数据

单个 1536 维 `float32` 向量约占用 6 KiB。除向量本身，还需要保存：

- HNSW 索引
- 分块文本
- 分块表中的重复文本
- JSONB 元数据
- PostgreSQL WAL
- 临时排序与索引构建空间

粗略估算：

| 分块量 | 仅原始向量 | 连同索引、文本和数据库开销的规划容量 |
| ---: | ---: | ---: |
| 10 万块 | 约 0.6 GiB | 建议预留 3–5 GiB |
| 50 万块 | 约 3 GiB | 建议预留 10–20 GiB |
| 100 万块 | 约 6 GiB | 建议预留 20–40 GiB |

### 8.2 其他磁盘占用

- 操作系统、JDK、Node、容器镜像和软件包：约 15–25 GiB。
- 原始文档和图片：取决于知识库规模。
- RocketMQ CommitLog、消费位点和日志。
- Neo4j 图数据和事务日志。
- PostgreSQL 备份。
- 应用和中间件日志。

因此：

- **50 GiB** 只适合小规模演示，并建议将文档对象存储外置。
- **100 GiB** 是单机部署较稳妥的起步容量。
- **200 GiB 以上** 适合本地保存较多文档、图数据和备份，或需要长期保留 RocketMQ 日志的场景。

## 9. 公网带宽

200 Mbps 峰值 BGP 带宽对本项目通常足够。模型调用和 MinerU 解析都是文本或小文件交互，主要时间花费在外部 AI 服务响应，而不是公网带宽。

需要关注的是：

- 大文件上传会短时占用带宽。
- 对象存储若直接公网下载，会产生持续流量。
- API 调用额度、并发限制和费用通常比服务器带宽更早成为瓶颈。

## 10. 部署方案选择

| 方案 | 建议配置 | 适用场景 | 风险 |
| --- | --- | --- | --- |
| 最节省方案 | 2C / 4G / 50G | 演示；中间件全部外置 | Swap 与 OOM 风险高 |
| 推荐单机方案 | 4C / 8G / 100G | 小团队、小知识库、低并发 | LightRAG 与 Neo4j 全本地时内存偏紧 |
| 完整自建方案 | 8C / 16G / 200G | 全功能、自建图数据库与对象存储 | 单机故障仍影响全部服务 |
| 分离方案 | 应用 2C4G；数据 4C8G 或云服务 | 希望提高稳定性 | 成本和运维复杂度增加 |

## 11. 可选功能开关对资源的影响

- `RAG_GRAPH_TYPE=none`：关闭 LightRAG 图谱召回，可节省 LightRAG 和部分外部请求资源；知识图谱展示和同步功能不可用。
- `RAG_MCP_ENABLED=false`：后端不连接 MCP Server，可节省一个 Java 服务及连接资源；MCP 工具类意图不可用。
- 减少 `MINERU_CONCURRENCY_LIMIT`：降低同时解析文档数，减少 CPU、内存和外部 API 突发。
- 将对象存储、PostgreSQL、Redis、RocketMQ 和 LightRAG 外置：显著降低单机内存与磁盘压力。

## 12. 部署前必须处理

1. 覆盖本地默认密码并轮换已有凭证。
2. 根据服务器内存设置 JVM、RocketMQ、PostgreSQL 和 Redis 的资源上限。
3. 为 PostgreSQL 和对象存储配置定期备份。
4. 为 RocketMQ 和日志配置保留与清理策略。
5. 通过 Nginx 统一提供 HTTPS，不直接暴露后端、数据库或消息队列端口。
6. 对 BM25 和文档入库链路做压测，确认知识库规模扩大后的内存曲线。
7. 当前仓库没有 Docker Compose 或一键部署脚本，需要补齐部署编排文件。
