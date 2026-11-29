# TestRAG 综合智能体

TestRAG 是一个面向企业知识库场景的 RAG（Retrieval-Augmented Generation，检索增强生成）综合智能体。项目将知识库管理、文档解析与分块、向量检索、意图识别、MCP 工具调用、会话记忆和知识图谱整合为一套可部署的前后端系统。

系统的主链路是：

**文档上传 → 异步解析 → 结构化分块 → 向量化入库 → 意图识别与路由 → 混合检索 → 重排 → 大模型生成 → 引用与链路追踪**

> 架构图使用 Mermaid 编写，GitHub 会自动渲染。完整部署步骤见 [DEPLOYMENT.md](./DEPLOYMENT.md)。

## 目录

- [项目能力](#项目能力)
- [一级功能结构](#一级功能结构)
- [二级功能结构](#二级功能结构)
- [系统总体架构](#系统总体架构)
- [核心业务链路](#核心业务链路)
- [仓库目录](#仓库目录)
- [技术栈](#技术栈)
- [核心设计](#核心设计)
- [数据与存储](#数据与存储)
- [主要接口](#主要接口)
- [本地启动](#本地启动)
- [部署模式](#部署模式)

## 项目能力

- **知识库问答**：基于 PostgreSQL + pgvector、BM25 和可选知识图谱进行三路召回，再通过 RRF 融合和 Cross-Encoder 重排生成回答。
- **完整文档处理**：支持文本文档、Markdown、CSV、Excel、Word、PDF、PPT 和图片等格式，并可按原文或增强解析档位处理。
- **异步知识加工**：文档分块通过 RocketMQ 异步执行，上传、解析、向量写入和状态回写互不阻塞。
- **意图驱动路由**：意图树支持 `DOMAIN → CATEGORY → TOPIC` 三层结构，以及 `KB`、`SYSTEM`、`MCP` 三种执行类型。
- **MCP 工具调用**：后端作为 MCP Client 发现并调用外部工具，独立 MCP Server 提供服务状态查询和权限调整示例。
- **会话记忆**：保留最近消息，并在消息量达到阈值后自动生成历史摘要，控制上下文长度。
- **智能体管理**：支持智能体档案、激活态和多个提示词槽位配置。
- **可观测链路**：问答返回检索命中数、路由模式、重写问题、选中意图、耗时和引用片段。
- **可选能力降级**：知识图谱不可用时继续使用向量与 BM25 检索；MCP 默认可按部署环境关闭。

## 一级功能结构

一级功能按用户可感知的业务域划分。管理端采用左侧导航，知识库、问答、智能体、意图及系统管理共同围绕企业知识的生产和消费展开。

```mermaid
flowchart TB
    U[企业用户 / 管理员]

    U --> A[认证与用户管理]
    U --> B[知识库管理]
    U --> C[智能问答与对话]
    U --> D[智能体与意图管理]
    U --> E[知识图谱与 MCP 扩展]
    U --> F[运营与系统管理]

    A --> A1[登录 / 会话 / 修改密码]
    A --> A2[用户创建、启停与角色管理]

    B --> B1[知识库生命周期]
    B --> B2[文档上传与预览]
    B --> B3[分块、向量与定时更新]

    C --> C1[知识库问答]
    C --> C2[历史会话与推荐问题]
    C --> C3[引用与链路追踪]

    D --> D1[智能体档案与提示词]
    D --> D2[意图树与执行路由]
    D --> D3[关键词映射与问题重写]

    E --> E1[LightRAG / Neo4j 知识图谱]
    E --> E2[MCP 工具发现与执行]

    F --> F1[总体情况]
    F --> F2[系统配置与部署]
```

## 二级功能结构

### 用户与系统

```mermaid
flowchart LR
    SYS[治理与系统]
    SYS --> DASH[总体情况]
    SYS --> AUTH[认证]
    SYS --> USER[用户管理]
    SYS --> CONFIG[运行配置]

    AUTH --> A1[账号密码登录]
    AUTH --> A2[Authorization 会话]
    AUTH --> A3[退出登录]
    AUTH --> A4[当前用户校验]

    USER --> U1[用户列表]
    USER --> U2[新增与编辑]
    USER --> U3[启用与停用]
    USER --> U4[管理员权限]

    CONFIG --> C1[模型与 API Key]
    CONFIG --> C2[检索引擎参数]
    CONFIG --> C3[图谱与 MCP 开关]
```

### 知识生产

```mermaid
flowchart TB
    KB[知识库与文档]

    KB --> KBASE[知识库管理]
    KBASE --> KB1[新建知识库]
    KBASE --> KB2[编辑知识库]
    KBASE --> KB3[Collection 绑定]
    KBASE --> KB4[删除与资源清理]

    KB --> DOC[文档管理]
    DOC --> DOC1[上传文件]
    DOC --> DOC2[解析与分块]
    DOC --> DOC3[原文预览与下载]
    DOC --> DOC4[处理日志与状态]
    DOC --> DOC5[定时刷新]

    KB --> CHUNK[分块与向量]
    CHUNK --> CH1[结构化 Block]
    CHUNK --> CH2[按预算切块]
    CHUNK --> CH3[Embedding]
    CHUNK --> CH4[pgvector 索引]
    CHUNK --> CH5[可选图谱同步]
```

### 问答与智能体

```mermaid
flowchart TB
    QA[问答与智能体]

    QA --> ASK[智能问答]
    ASK --> Q1[问题校验]
    ASK --> Q2[关键词重写]
    ASK --> Q3[意图识别]
    ASK --> Q4[混合检索与重排]
    ASK --> Q5[答案生成]
    ASK --> Q6[引用与 Trace]

    QA --> CHAT[会话]
    CHAT --> H1[历史会话]
    CHAT --> H2[最近消息]
    CHAT --> H3[历史摘要]
    CHAT --> H4[推荐问题]

    QA --> AGENT[智能体]
    AGENT --> G1[档案与激活]
    AGENT --> G2[提示词槽位]
    AGENT --> G3[内置智能体保护]

    QA --> INTENT[意图管理]
    INTENT --> I1[DOMAIN 领域]
    INTENT --> I2[CATEGORY 分类]
    INTENT --> I3[TOPIC 主题]
    INTENT --> I4[KB / SYSTEM / MCP 路由]
    INTENT --> I5[关键词映射]
    INTENT --> I6[意图树可视化]
```

## 系统总体架构

系统采用前后端分离和分层模块化设计。前端负责管理控制台和交互，Spring Boot 后端负责领域编排与 RAG 工作流，独立 MCP Server 负责工具协议服务，PostgreSQL、Redis、对象存储和消息队列负责持久化与基础设施能力。

```mermaid
flowchart TB
    subgraph Client[客户端层]
        Browser[浏览器]
        Vue[Vue 3 管理控制台]
        Browser --> Vue
    end

    subgraph Edge[接入层]
        Nginx[Nginx / Vite Dev Proxy]
    end

    subgraph Backend[Spring Boot 后端 :8090]
        API[REST Controller]
        AUTH[Sa-Token 鉴权]
        KB[知识库领域]
        INGEST[解析 / 分块 / 入库内核]
        INTENT[意图识别与路由]
        RAG[混合检索与融合]
        QA[问答编排]
        MEMORY[会话记忆]
        AGENT[智能体与提示词]
        MCPC[MCP Client]
    end

    subgraph Data[数据与中间件]
        PG[(PostgreSQL + pgvector)]
        Redis[(Redis)]
        S3[(S3 / MinIO)]
        MQ[(RocketMQ)]
    end

    subgraph External[外部能力]
        MinerU[MinerU SaaS]
        LLM[SiliconFlow<br/>Chat / Embedding / Rerank / VLM]
        Graph[LightRAG + Neo4j<br/>可选]
        MCPS[MCP Server :9099<br/>可选]
    end

    Vue --> Nginx --> API
    API --> AUTH
    API --> KB
    API --> QA
    API --> AGENT
    KB --> INGEST
    QA --> INTENT --> RAG --> QA
    QA --> MEMORY
    MCPC --> MCPS

    KB --> S3
    KB --> MQ --> INGEST
    INGEST --> PG
    QA --> PG
    INTENT --> Redis
    AUTH --> Redis
    KB --> Redis

    INGEST --> MinerU
    INGEST --> LLM
    RAG --> LLM
    RAG --> Graph
```

## 核心业务链路

### 文档入库链路

文档上传接口只负责接收文件、识别基础信息和创建异步任务。耗时的解析、分块、向量化和索引写入由消费者完成，避免 HTTP 请求长时间占用。

```mermaid
sequenceDiagram
    autonumber
    actor User as 管理员
    participant FE as Vue 前端
    participant API as 文档 Controller
    participant Store as S3 / MinIO
    participant MQ as RocketMQ
    participant Worker as 分块消费者
    participant Kernel as IngestionKernel
    participant Model as Embedding / VLM
    participant DB as PostgreSQL + pgvector

    User->>FE: 选择知识库并上传文件
    FE->>API: POST 文档上传
    API->>Store: 保存原始文件
    API->>DB: 创建文档与分块任务记录
    API->>MQ: 发送异步处理消息
    API-->>FE: 返回上传结果
    MQ->>Worker: 投递分块任务
    Worker->>Store: 读取原始文件
    Worker->>Kernel: 执行统一摄取内核
    Kernel->>Kernel: ① 识别 MIME
    Kernel->>Kernel: ② 按格式和档位解析
    Kernel->>Kernel: ③ 生成结构化 Block 与 Chunk
    Kernel->>Model: ④ 批量生成 Embedding
    Kernel->>DB: ⑤ 写入分块与向量
    Worker->>DB: 更新任务状态与处理日志
```

### 问答与智能体链路

问答主流程采用确定性编排：大模型参与问题理解、意图打分、参数提取和答案生成，但权限、阈值、召回数量、路由和降级规则由后端控制。

```mermaid
flowchart LR
    Q[用户问题] --> V[参数与长度校验]
    V --> RW[关键词映射<br/>问题重写]
    RW --> IR[意图识别<br/>子问题拆分]
    IR --> CL{需要澄清?}
    CL -- 是 --> ASK[返回澄清问题]
    CL -- 否 --> RT{执行路由}

    RT -- 无命中 --> FB[回退当前知识库]
    RT -- KB --> KB[绑定 Collection]
    RT -- MCP --> MT[发现工具<br/>提取参数<br/>执行工具]
    RT -- SYSTEM --> SP[系统提示词]

    FB --> RET
    KB --> RET[三路并行召回]
    RET --> VEC[Vector / pgvector]
    RET --> BM25[BM25]
    RET --> GRAPH[Knowledge Graph]
    VEC --> RRF
    BM25 --> RRF
    GRAPH --> RRF
    RRF[RRF 融合] --> RERANK[Cross-Encoder 重排]

    RERANK --> CTX[知识上下文]
    MT --> CTX
    SP --> CTX
    CTX --> MEM[最近消息 + 历史摘要]
    MEM --> LLM[大模型生成]
    LLM --> OUT[答案 / 引用 / Trace]
    OUT --> PERSIST[保存会话与记忆]
```

## 仓库目录

```text
Ragagent/
├─ backend/                         Spring Boot 主后端
│  ├─ prompts/                      内置智能体提示词
│  ├─ src/main/java/org/example/testrag/
│  │  ├─ common/                    通用返回、异常、上下文与检索模型
│  │  ├─ config/                    Spring、RAG、鉴权等配置
│  │  ├─ controller/                认证、用户、智能体、关键词映射
│  │  ├─ core/
│  │  │  ├─ parser/                 MIME 识别与多格式文档解析
│  │  │  ├─ chunk/                  Block 感知的结构化分块
│  │  │  ├─ ingest/                 解析→分块→向量→索引统一内核
│  │  │  ├─ prompt/                 智能体提示词解析
│  │  │  └─ rewrite/                关键词映射与问题重写
│  │  ├─ intent/                    意图树、意图识别与执行路由
│  │  ├─ knowledge/                 知识库、文档、分块、MQ、调度、图谱同步
│  │  ├─ qa/                        问答、会话、推荐与记忆
│  │  ├─ rag/                       存储、向量、BM25、融合、LLM、MCP
│  │  └─ service/                   认证、用户与智能体管理服务
│  └─ src/main/resources/
│     ├─ application.yml            主配置
│     └─ db/                        建表与演示数据 SQL
├─ frontend/                        Vue 3 + Vite 管理控制台
│  └─ src/
│     ├─ api/                       REST API 封装
│     ├─ components/                布局、顶部导航
│     ├─ config/                    功能开关
│     ├─ router/                    路由与登录守卫
│     └─ views/                     知识库、问答、意图、智能体等页面
├─ mcp-server/                      独立 Spring Boot MCP Server
├─ docs/                            资源评估等设计文档
├─ DEPLOYMENT.md                   云服务器演示部署说明
└─ README.md                       项目架构与使用说明
```

## 技术栈

| 层次 | 技术与用途 |
| --- | --- |
| 前端 | Vue 3、Vue Router、Vite、Axios、AntV G6、Lucide Icons |
| 后端 | Java 17、Spring Boot 3.5、MyBatis-Plus |
| 鉴权 | Sa-Token、Redis 会话、BCrypt |
| 数据库 | PostgreSQL、pgvector、JSONB |
| 检索 | pgvector 向量检索、BM25、RRF、Cross-Encoder Rerank |
| 文档处理 | Apache Tika、POI、CommonMark、MinerU SaaS、VLM 图生文 |
| 异步与任务 | RocketMQ、Redisson 分布式信号量/锁 |
| 对象存储 | S3 兼容接口、MinIO |
| 大模型 | SiliconFlow Chat、Embedding、Rerank、Vision |
| 智能体扩展 | MCP Java SDK、LightRAG、Neo4j（可选） |

## 核心设计

### 统一摄取内核

`DefaultIngestionKernel` 固定执行五步：

1. 识别 MIME 类型；
2. 根据 MIME 与解析档位选择解析器；
3. 将结构化 Block 切分为 Chunk；
4. 根据目标向量空间生成 Embedding；
5. 替换文档对应的分块与向量索引。

摄取内核不直接维护任务状态和日志，任务生命周期由知识库领域与 MQ 消费者负责，便于复用和测试。

### 意图树与确定性路由

意图树支持三层结构：

| 层级 | 枚举 | 示例 |
| --- | --- | --- |
| 第一层 | `DOMAIN` | 集团信息化、业务系统、中间件环境 |
| 第二层 | `CATEGORY` | 人事、OA、Redis |
| 第三层 | `TOPIC` | 系统介绍、数据安全、架构设计 |

执行类型分为：

- `KB`：进入知识库混合检索；
- `SYSTEM`：使用系统型提示词直接回答；
- `MCP`：调用外部工具并把结果注入回答上下文。

当没有命中意图时，系统回退到用户当前选择的知识库。存在多个子问题或执行类型时，后端合并 KB 上下文与 MCP 结果后统一生成答案。

### 可降级的混合检索

三条召回通道并行执行：

1. **向量召回**：捕获语义相似内容；
2. **BM25 召回**：补充关键词和专有名词命中；
3. **图谱召回**：补充实体与关系证据。

结果经过 RRF 融合和 Cross-Encoder 重排。知识图谱失败时只记录告警，主链路继续使用向量与 BM25。

### 会话记忆与上下文控制

- 每轮问答保存问题、答案、引用与 Trace；
- 每次生成时加载最近若干条消息；
- 当历史消息达到阈值后，异步压缩为事实摘要；
- 后续请求同时携带历史摘要和最近消息，降低 Token 消耗。

## 数据与存储

| 数据域 | 主要表 / 存储 | 说明 |
| --- | --- | --- |
| 用户 | `t_user` | 用户、角色、密码哈希和逻辑删除 |
| 知识库 | `t_knowledge_base` | 知识库、Collection 和状态 |
| 文档 | `t_knowledge_document` | 原文件信息与解析状态 |
| 分块 | `t_knowledge_chunk` | 文本分块、来源与索引信息 |
| 向量 | `t_knowledge_vector` | pgvector 向量数据 |
| 处理日志 | `t_knowledge_document_chunk_log` | 分块过程与错误记录 |
| 定时任务 | `t_knowledge_document_schedule` | 文档定时刷新配置 |
| 会话 | `t_qa_conversation` | 对话、消息统计与历史摘要 |
| 意图 | `t_intent_node` | 三层意图树与执行路由 |
| 智能体 | `agent_profile`、`t_agent_profile`、`t_agent_prompt` | 档案、激活态与提示词 |
| 问题重写 | `query_term_mapping` | 关键词映射和重写规则 |
| 文件 | S3 / MinIO | 原始文档、图片与解析资产 |
| 缓存 | Redis | 会话、意图树、关键词映射、锁和信号量 |

数据库初始化脚本位于 `backend/src/main/resources/db/`。正式环境应按 [DEPLOYMENT.md](./DEPLOYMENT.md) 的顺序执行建表脚本，并替换默认账号和演示数据。

## 主要接口

后端默认端口为 `8090`，前端开发服务器通过 `/api` 代理到后端。接口统一返回包装结果。

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| `POST` | `/auth/login` | 登录 |
| `POST` | `/auth/logout` | 退出登录 |
| `GET` | `/auth/me` | 获取当前用户并校验会话 |
| `POST` | `/qa/ask` | 知识库问答 |
| `GET/POST/PUT/DELETE` | `/knowledge-base/**` | 知识库管理 |
| `GET/POST/PUT/DELETE` | `/knowledge-base/{kb-id}/docs/**` | 文档与异步分块 |
| `GET/POST/PUT/DELETE` | `/knowledge-base/docs/{doc-id}/chunks/**` | 分块管理 |
| `GET/POST/PUT/DELETE` | `/intent-tree/**` | 意图树管理 |
| `GET/POST/PUT/DELETE` | `/mappings/**` | 关键词映射 |
| `GET/POST/PUT/DELETE` | `/agents/**` | 智能体与提示词管理 |
| `GET/POST/PUT/DELETE` | `/user/**` | 用户管理 |

具体请求和响应结构以各 Controller 及 `frontend/src/api/` 中的调用封装为准。

## 本地启动

### 环境要求

- Java 17+
- Maven 3.9+
- Node.js `22.18+` 或 `24.12+`
- PostgreSQL 16 + pgvector
- Redis
- RocketMQ NameServer / Broker
- S3 兼容对象存储（推荐 MinIO）
- SiliconFlow API Key

如需完整解析 PDF、Word、PPT 和 Excel 高保真版面，需要配置 MinerU API Key。

### 1. 初始化数据库

按顺序执行 `backend/src/main/resources/db/` 下的建表脚本，至少包括：

```text
t_user.sql
t_knowledge_base.sql
t_knowledge_document.sql
t_knowledge_chunk.sql
t_knowledge_vector.sql
t_knowledge_document_chunk_log.sql
t_knowledge_document_schedule.sql
t_qa_conversation.sql
t_intent_node.sql
agent_profile.sql
query_term_mapping.sql
```

### 2. 配置后端环境变量

后端读取的主要环境变量：

```dotenv
DB_URL=jdbc:postgresql://127.0.0.1:5432/testrag?client_encoding=UTF8
DB_USERNAME=testrag
DB_PASSWORD=change_me

REDIS_HOST=127.0.0.1
REDIS_PORT=6379
REDIS_PASSWORD=

ROCKETMQ_NAME_SERVER=127.0.0.1:9876

S3_ENDPOINT=http://127.0.0.1:9100
S3_ACCESS_KEY=change_me
S3_SECRET_KEY=change_me
S3_KB_BUCKET=testrag-sources
S3_ASSET_BUCKET=testrag-assets
S3_PUBLIC_URL=

SILICONFLOW_API_KEY=change_me
MINERU_API_KEY=

RAG_GRAPH_TYPE=none
RAG_MCP_ENABLED=false
```

生产环境请使用密钥管理或受限环境文件保存凭证，不要将真实密钥提交到 Git。

### 3. 启动后端

```bash
cd backend
mvn spring-boot:run
```

默认地址：`http://localhost:8090`

### 4. 启动前端

```bash
cd frontend
npm ci
npm run dev
```

默认地址：`http://localhost:5180`

### 5. 可选启动 MCP Server

```bash
cd mcp-server
mvn spring-boot:run
```

默认地址：`http://localhost:9099/mcp`

启动后在主后端设置：

```dotenv
RAG_MCP_ENABLED=true
MCP_SERVER_URL=http://127.0.0.1:9099/mcp
```

## 部署模式

| 模式 | 启用组件 | 适用场景 |
| --- | --- | --- |
| 开发模式 | 前后端 + PostgreSQL + Redis + RocketMQ + MinIO | 本地开发与联调 |
| 轻量演示 | 关闭 LightRAG、Neo4j 和 MCP，保留 pgvector + BM25 | 2C4G 云服务器演示 |
| 完整智能体 | 增加 MCP，并可按需启用 LightRAG + Neo4j | 需要工具调用或图谱增强 |

前端知识图谱入口由以下开关控制：

```dotenv
VITE_KNOWLEDGE_GRAPH_ENABLED=false
```

后端知识图谱开关：

```dotenv
RAG_GRAPH_TYPE=none
# 或
RAG_GRAPH_TYPE=lightrag
LIGHTRAG_BASE_URL=http://127.0.0.1:9621
LIGHTRAG_API_KEY=change_me
```

更完整的服务器、Nginx、systemd、Docker Compose、初始化与故障排查步骤，请参阅 [DEPLOYMENT.md](./DEPLOYMENT.md)。
