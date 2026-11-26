# 阶段 6.6 调度（Schedule）执行提示词

> 复刻蓝本：`E:\IdeaProjects\ragent`（包根 `com.nageoffer.ai.ragent`，多 module）
> 目标工程：`E:\IdeaProjects\testrag\backend`（单 module，包根 `org.example.testrag`）
> 本文件自包含：所有源码已内联，无需再查阅蓝本或其它参考文件。
> 编译：`cd E:\IdeaProjects\testrag\backend; .\mvnw.cmd -DskipTests compile`
> 本阶段交付「URL 来源文档的定时刷新调度」全链路：建表 → 远程拉取 → DB 分布式锁 → 到期扫描 → 刷新执行 → 状态写回，并落实 6.4 留下的 3 处 `TODO [阶段6.6]` 与 upload/update 的 URL 调度分支。
> **不含**功能12 文档启用/禁用（`enable`），但交付其将调用的 `syncScheduleIfExists`。

---

## §0 硬约束与复刻约定（逐条遵守）

1. **删 License 头**：每个文件直接以 `package` 开头，不保留 Apache License 注释块。
2. **包名替换**：`com.nageoffer.ai.ragent.*` → `org.example.testrag.*`。
3. **异常替换**：`framework.exception.ServiceException|ClientException` → `common.convention.exception.ServiceException|ClientException`。
4. **上下文**：`framework.context.{UserContext,LoginUser}` → `common.context.{UserContext,LoginUser}`。
5. **永久忽略审计**：`@LogRecord`、`bizChangeLogContext`、`audit` 包一律**不引入**；蓝本中 `bizChangeLogContext.skip()` 对应控制流一律改为等价的直接 `return`。
6. **不简化**守卫 / 校验 / 事务 / 锁与心跳逻辑，保留蓝本注释里的设计理由。
7. **不要新增无关代码**，不要顺手重构 6.1-6.4、页面2/页面3 已交付的文件（除 §3 Batch D 明确列出的接线编辑点外）。

### 关键差异（testrag 与蓝本不同，必须按 testrag 现状写）

| 项 | 蓝本 ragent | testrag 现状（本阶段按此写） |
|---|---|---|
| `HttpClientHelper` 位置 | `ingestion.util.HttpClientHelper` | testrag **无 ingestion 包**，放 `org.example.testrag.rag.infra.http.HttpClientHelper`（rag/infra 是 testrag 外部基础设施聚集地） |
| OkHttpClient bean | `syncHttpClient` | **已存在**：`org.example.testrag.config.HttpClientConfig#syncHttpClient`，直接注入复用，不要重建 |
| 线程池配置 | `rag.config.ThreadPoolExecutorConfig`（含 9 个 bean） | testrag **无该类**，本阶段新建 `org.example.testrag.config.ThreadPoolExecutorConfig` 但**只含 `knowledgeChunkExecutor` 一个 bean**（pom 已有 transmittable-thread-local 依赖，沿用 `TtlExecutors`） |
| `@EnableScheduling` | 蓝本启动类有 | testrag `TestragApplication` **没有**，本阶段补加 |
| `ScheduleServiceImpl` 最小间隔 | `@Value("${rag.knowledge.schedule.min-interval-seconds:60}")` | 改为注入 `KnowledgeScheduleProperties`（同包已建），减少 `@Value` 散点 |
| `update()` 中 cron 校验间隔 | 硬编码 `60` | 改用 `scheduleProperties.getMinIntervalSeconds()`，与 upsert 保持一致 |
| 审计 `@LogRecord` / `bizChangeLogContext` | 全部方法带 | **一律不引入** |
| `ScheduleRefreshProcessor` 依赖 | 注入 `KnowledgeDocumentServiceImpl` 具体类调 `chunkDocument` | 保持一致（接口不加 `chunkDocument`，避免污染接口；`chunkDocument` 作为 Impl 公有方法新增） |
| `enable()` | 调 `syncScheduleIfExists` | **功能12 不在本阶段**，`syncScheduleIfExists` 交付但暂无调用方 |

---

## §1 本阶段目标与层职责

- **调度元数据（DB）**：`t_knowledge_document_schedule`（每文档一行，`uk_doc_id`）承载 cron、开关、下次执行时间、上次执行结果、变更检测指纹（etag/lastModified/contentHash）、分布式锁字段；`t_knowledge_document_schedule_exec` 承载每次执行记录。
- **远程拉取（`knowledge.handler`）**：`RemoteFileFetcher` 负责 HEAD 预检、ETag/Last-Modified/SHA-256 三层变更检测、流式下载落临时文件（带大小上限）；上传场景 `fetchAndStore` 直接入对象存储。
- **分布式锁（`knowledge.schedule`）**：`ScheduleLockManager` 基于 DB 行（`lock_owner`/`lock_until`）的 tryAcquire/renew/release + 单线程心跳续约，支持多实例部署。
- **状态写回（`knowledge.schedule`）**：`ScheduleStateManager` 所有写回都带 `lock_owner` 条件（`updateScheduleIfOwned`），锁失效后不再写主表、只在执行记录上追加备注。
- **扫描与执行**：`KnowledgeDocumentScheduleJob` 周期扫描到期任务提交线程池；`ScheduleRefreshProcessor` 按状态机 Phase（INIT → DOC_OCCUPIED → CHUNK_STARTED → CHUNK_COMPLETED → FILE_SWITCHED）执行刷新：拉远程 → 变更检测 → 抢文档运行权 → 上传新文件 → 同步分块（复用 `runChunkTask`）→ 切换文件元数据 → 清理旧文件。
- **服务编排接线**：upload URL 分支落地、cron 校验落实、startChunk 本地事务补 `upsertSchedule`、delete 补 `deleteByDocId`、update 增调度字段编辑。
- **卡死恢复**：`recoverStuckRunningDocuments` 每分钟扫描，把超时 RUNNING 文档重置为 FAILED。

**为什么不走 MQ**：定时刷新是单文档串行长任务，且需要跨实例互斥与执行记录留痕；DB 行锁 + 心跳比 MQ 更贴合「到期即跑、跑了留痕、崩了可恢复」的语义。

---

## §2 现状盘点与决策点

### 2.1 testrag 已存在（**直接复用，不要重写**）

- `common/convention/exception/{ClientException,ServiceException}`、`common/context/{UserContext,LoginUser}`
- `config/HttpClientConfig#syncHttpClient`（OkHttpClient bean）
- `rag/service/FileStorageService`：`upload(String namespace, InputStream content, long size, String originalFilename, String contentType)`、`deleteByUrl(String)`
- `rag/dto/StoredFileDTO`（字段：`originalFilename`/`url`/`detectedType`/`size`/`mimeType`）
- `knowledge/service/impl/KnowledgeDocumentServiceImpl`：6.4 已交付，内含 `runChunkTask`（私有）、`documentRef`、3 处 `TODO [阶段6.6]`（startChunk L217 附近 / validateSourceAndSchedule L352 附近 / delete L454 附近）
- `knowledge/dao/entity/{KnowledgeDocumentDO,KnowledgeBaseDO}`、`knowledge/dao/mapper/{KnowledgeDocumentMapper,KnowledgeBaseMapper}`
- `knowledge/enums/{DocumentStatus,SourceType}`
- `knowledge/controller/request/KnowledgeDocumentUploadRequest`：已有 `sourceLocation/scheduleEnabled(Boolean)/scheduleCron` 字段
- pom 已具备：okhttp 4.12.0、hutool-all 5.8.37、transmittable-thread-local 2.14.5

### 2.2 testrag 待建（本阶段交付）

- 两张表 DDL（PostgreSQL，见 §4.1）
- `knowledge/enums/ScheduleRunStatus`
- `knowledge/dao/entity/{KnowledgeDocumentScheduleDO, KnowledgeDocumentScheduleExecDO}` + 两个 Mapper
- `knowledge/config/KnowledgeScheduleProperties`
- `knowledge/schedule/`：`CronScheduleHelper`、`ScheduleLockLease`、`ScheduleLockManager`、`ScheduleStateContext`、`ScheduleStateManager`、`DocumentStatusHelper`、`ScheduleRefreshProcessor`、`KnowledgeDocumentScheduleJob`
- `rag/infra/http/HttpClientHelper`
- `knowledge/handler/RemoteFileFetcher`
- `knowledge/service/KnowledgeDocumentScheduleService` + `impl/KnowledgeDocumentScheduleServiceImpl`
- `config/ThreadPoolExecutorConfig`（仅 `knowledgeChunkExecutor`）

### 2.3 编辑点（Batch D，见 §4.20-§4.22）

- `TestragApplication`：`@EnableScheduling`
- `KnowledgeDocumentUpdateRequest`：+`sourceLocation`/`scheduleEnabled(Integer)`/`scheduleCron`
- `KnowledgeDocumentServiceImpl`：+3 个依赖字段、`chunkDocument` 公有方法、4 处 TODO/桩替换、update 增调度分支

### 2.4 决策点（已定，按此执行）

- **D1** `HttpClientHelper` 放 `rag/infra/http`（testrag 无 ingestion 包）。
- **D2** `ScheduleRefreshProcessor` 注入 `KnowledgeDocumentServiceImpl` 具体类（与蓝本一致，接口不加 `chunkDocument`）。
- **D3** 线程池配置只建 `knowledgeChunkExecutor`，沿用 `TtlExecutors` 包装。
- **D4** `UpdateRequest.scheduleEnabled` 用 `Integer`（与蓝本一致；UploadRequest 的 `Boolean` 不动）。
- **D5** `ScheduleServiceImpl` 与 `update()` 的 cron 最小间隔统一走 `KnowledgeScheduleProperties.getMinIntervalSeconds()`（替代蓝本的 `@Value` 散点与硬编码 60）。
- **D6** `syncScheduleIfExists` 本阶段交付但无调用方，留给功能12 `enable()`。
- **D7** `TestragApplication` 补 `@EnableScheduling`，不加其它注解。

---

## §3 文件清单与执行批次

执行顺序：**A → B → C → D**，每批结束跑一次编译；A 批先执行 DDL。

| 批次 | 文件 | 动作 |
|---|---|---|
| **A** | §4.1 DDL（两张表） | 在 testrag 库手动执行 |
| A | `knowledge/enums/ScheduleRunStatus.java` | 新建（§4.2） |
| A | `knowledge/dao/entity/KnowledgeDocumentScheduleDO.java` | 新建（§4.3） |
| A | `knowledge/dao/entity/KnowledgeDocumentScheduleExecDO.java` | 新建（§4.4） |
| A | `knowledge/dao/mapper/KnowledgeDocumentScheduleMapper.java` | 新建（§4.5） |
| A | `knowledge/dao/mapper/KnowledgeDocumentScheduleExecMapper.java` | 新建（§4.6） |
| A | `knowledge/config/KnowledgeScheduleProperties.java` | 新建（§4.7） |
| A | `knowledge/schedule/CronScheduleHelper.java` | 新建（§4.8） |
| A | `knowledge/schedule/ScheduleLockLease.java` | 新建（§4.9） |
| **B** | `rag/infra/http/HttpClientHelper.java` | 新建（§4.10） |
| B | `knowledge/handler/RemoteFileFetcher.java` | 新建（§4.11） |
| B | `knowledge/schedule/ScheduleLockManager.java` | 新建（§4.12） |
| B | `knowledge/schedule/ScheduleStateContext.java` | 新建（§4.13） |
| B | `knowledge/schedule/ScheduleStateManager.java` | 新建（§4.14） |
| B | `knowledge/schedule/DocumentStatusHelper.java` | 新建（§4.15） |
| **C** | `knowledge/schedule/ScheduleRefreshProcessor.java` | 新建（§4.16） |
| C | `knowledge/schedule/KnowledgeDocumentScheduleJob.java` | 新建（§4.17） |
| C | `knowledge/service/KnowledgeDocumentScheduleService.java` | 新建（§4.18） |
| C | `knowledge/service/impl/KnowledgeDocumentScheduleServiceImpl.java` | 新建（§4.19） |
| C | `config/ThreadPoolExecutorConfig.java` | 新建（§4.20） |
| **D** | `TestragApplication.java` | 编辑：+`@EnableScheduling`（§4.21） |
| D | `knowledge/controller/request/KnowledgeDocumentUpdateRequest.java` | 编辑：+3 字段（§4.22） |
| D | `knowledge/service/impl/KnowledgeDocumentServiceImpl.java` | 编辑：接线（§4.23） |

> **编译前自查**：`ScheduleRefreshProcessor` 依赖 `KnowledgeDocumentServiceImpl` 具体类，后者依赖 `KnowledgeDocumentScheduleService` 接口——两者无循环依赖。`KnowledgeDocumentScheduleJob` 注入 `Executor knowledgeChunkExecutor` 按字段名匹配 bean 名。

---

## §4 完整源码与编辑指令

### 4.1 DDL（先在 testrag 库手动执行）

```sql
CREATE TABLE t_knowledge_document_schedule (
    id                VARCHAR(20)       NOT NULL PRIMARY KEY,
    doc_id            VARCHAR(20)       NOT NULL,
    kb_id             VARCHAR(20)       NOT NULL,
    cron_expr         VARCHAR(64),
    enabled           SMALLINT     DEFAULT 0,
    next_run_time     TIMESTAMP,
    last_run_time     TIMESTAMP,
    last_success_time TIMESTAMP,
    last_status       VARCHAR(16),
    last_error        VARCHAR(512),
    last_etag         VARCHAR(256),
    last_modified     VARCHAR(256),
    last_content_hash VARCHAR(128),
    lock_owner        VARCHAR(128),
    lock_until        TIMESTAMP,
    create_time       TIMESTAMP  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time       TIMESTAMP  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_doc_id UNIQUE (doc_id)
);
CREATE INDEX idx_next_run ON t_knowledge_document_schedule (next_run_time);
CREATE INDEX idx_lock_until ON t_knowledge_document_schedule (lock_until);
COMMENT ON TABLE t_knowledge_document_schedule IS '知识库文档定时刷新任务表';

CREATE TABLE t_knowledge_document_schedule_exec (
    id            VARCHAR(20)       NOT NULL PRIMARY KEY,
    schedule_id   VARCHAR(20)       NOT NULL,
    doc_id        VARCHAR(20)       NOT NULL,
    kb_id         VARCHAR(20)       NOT NULL,
    status        VARCHAR(16)  NOT NULL,
    message       VARCHAR(512),
    start_time    TIMESTAMP,
    end_time      TIMESTAMP,
    file_name     VARCHAR(512),
    file_size     BIGINT,
    content_hash  VARCHAR(128),
    etag          VARCHAR(256),
    last_modified VARCHAR(256),
    create_time   TIMESTAMP  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   TIMESTAMP  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_schedule_time ON t_knowledge_document_schedule_exec (schedule_id, start_time);
CREATE INDEX idx_doc_id_exec ON t_knowledge_document_schedule_exec (doc_id);
COMMENT ON TABLE t_knowledge_document_schedule_exec IS '知识库文档定时刷新执行记录';
```

> 两张表都**无 deleted 列**（物理删除），均有 `create_time/update_time` 由 MyBatis-Plus 自动填充。

### 4.2 `knowledge/enums/ScheduleRunStatus.java`（新建）

```java
package org.example.testrag.knowledge.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 定时任务执行状态
 */
@Getter
@RequiredArgsConstructor
public enum ScheduleRunStatus {

    /**
     * 正在运行
     */
    RUNNING("running"),

    /**
     * 执行成功
     */
    SUCCESS("success"),

    /**
     * 执行失败
     */
    FAILED("failed"),

    /**
     * 已跳过
     */
    SKIPPED("skipped");

    private final String code;
}
```

### 4.3 `knowledge/dao/entity/KnowledgeDocumentScheduleDO.java`（新建）

```java
package org.example.testrag.knowledge.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 知识库文档定时刷新任务实体
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_knowledge_document_schedule")
public class KnowledgeDocumentScheduleDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 文档 ID
     */
    private String docId;

    /**
     * 知识库 ID
     */
    private String kbId;

    /**
     * 定时表达式
     */
    private String cronExpr;

    /**
     * 是否启用定时
     */
    private Integer enabled;

    /**
     * 下次执行时间
     */
    private Date nextRunTime;

    /**
     * 上次执行时间
     */
    private Date lastRunTime;

    /**
     * 上次成功时间
     */
    private Date lastSuccessTime;

    /**
     * 上次执行状态
     */
    private String lastStatus;

    /**
     * 上次错误信息
     */
    private String lastError;

    /**
     * 上次 ETag
     */
    private String lastEtag;

    /**
     * 上次 Last-Modified
     */
    private String lastModified;

    /**
     * 上次内容哈希
     */
    private String lastContentHash;

    /**
     * 锁持有者
     */
    private String lockOwner;

    /**
     * 锁到期时间
     */
    private Date lockUntil;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
```

### 4.4 `knowledge/dao/entity/KnowledgeDocumentScheduleExecDO.java`（新建）

```java
package org.example.testrag.knowledge.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 知识库文档定时刷新执行记录实体
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_knowledge_document_schedule_exec")
public class KnowledgeDocumentScheduleExecDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 定时任务 ID
     */
    private String scheduleId;

    /**
     * 文档 ID
     */
    private String docId;

    /**
     * 知识库 ID
     */
    private String kbId;

    /**
     * 执行状态
     */
    private String status;

    /**
     * 执行信息
     */
    private String message;

    /**
     * 开始时间
     */
    private Date startTime;

    /**
     * 结束时间
     */
    private Date endTime;

    /**
     * 文件名
     */
    private String fileName;

    /**
     * 文件大小
     */
    private Long fileSize;

    /**
     * 内容哈希
     */
    private String contentHash;

    /**
     * ETag
     */
    private String etag;

    /**
     * Last-Modified
     */
    private String lastModified;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
```

### 4.5 `knowledge/dao/mapper/KnowledgeDocumentScheduleMapper.java`（新建）

```java
package org.example.testrag.knowledge.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleDO;

public interface KnowledgeDocumentScheduleMapper extends BaseMapper<KnowledgeDocumentScheduleDO> {
}
```

### 4.6 `knowledge/dao/mapper/KnowledgeDocumentScheduleExecMapper.java`（新建）

```java
package org.example.testrag.knowledge.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleExecDO;

public interface KnowledgeDocumentScheduleExecMapper extends BaseMapper<KnowledgeDocumentScheduleExecDO> {
}
```

### 4.7 `knowledge/config/KnowledgeScheduleProperties.java`（新建）

```java
package org.example.testrag.knowledge.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.validation.annotation.Validated;

/**
 * 知识库定时任务配置
 */
@Data
@Validated
@Configuration
@ConfigurationProperties(prefix = "rag.knowledge.schedule")
public class KnowledgeScheduleProperties {

    /**
     * 定时扫描间隔（毫秒）
     */
    private Long scanDelayMs = 10000L;

    /**
     * 分布式锁持有时长（秒）
     */
    private Long lockSeconds = 900L;

    /**
     * 每次扫描批量大小
     */
    private Integer batchSize = 20;

    /**
     * 定时拉取最小间隔（秒）
     */
    private Long minIntervalSeconds = 60L;

    /**
     * RUNNING 状态超时阈值（分钟），超过此时间未完成的文档重置为 FAILED
     */
    private Long runningTimeoutMinutes = 30L;
}
```

### 4.8 `knowledge/schedule/CronScheduleHelper.java`（新建）

```java
package org.example.testrag.knowledge.schedule;

import org.springframework.scheduling.support.CronExpression;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;

/**
 * Cron 工具类
 */
public final class CronScheduleHelper {

    private CronScheduleHelper() {
    }

    public static Date nextRunTime(String cron, Date from) {
        if (!StringUtils.hasText(cron) || from == null) {
            return null;
        }
        CronExpression expression = CronExpression.parse(cron.trim());
        LocalDateTime fromTime = LocalDateTime.ofInstant(from.toInstant(), ZoneId.systemDefault());
        LocalDateTime next = expression.next(fromTime);
        if (next == null) {
            return null;
        }
        return Date.from(next.atZone(ZoneId.systemDefault()).toInstant());
    }

    public static boolean isIntervalLessThan(String cron, Date from, long minSeconds) {
        if (!StringUtils.hasText(cron) || from == null) {
            return true;
        }
        CronExpression expression = CronExpression.parse(cron.trim());
        LocalDateTime fromTime = LocalDateTime.ofInstant(from.toInstant(), ZoneId.systemDefault());
        LocalDateTime first = expression.next(fromTime);
        if (first == null) {
            return true;
        }
        LocalDateTime second = expression.next(first);
        if (second == null) {
            return true;
        }
        long diffSeconds = Duration.between(first, second).getSeconds();
        return diffSeconds < minSeconds;
    }
}
```

### 4.9 `knowledge/schedule/ScheduleLockLease.java`（新建）

```java
package org.example.testrag.knowledge.schedule;

public record ScheduleLockLease(String scheduleId, String lockToken) {
}
```

### 4.10 `rag/infra/http/HttpClientHelper.java`（新建）

```java
package org.example.testrag.rag.infra.http;

import org.example.testrag.common.convention.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * HTTP 请求工具类，用于获取网络资源
 */
@Component
@RequiredArgsConstructor
public class HttpClientHelper {

    @Qualifier("syncHttpClient")
    private final OkHttpClient client;

    public HttpFetchResponse get(String url, Map<String, String> headers) {
        return doGet(url, headers, -1);
    }

    public HttpFetchResponse getWithLimit(String url, Map<String, String> headers, long maxBytes) {
        return doGet(url, headers, maxBytes);
    }

    public HttpFetchStream openStream(String url, Map<String, String> headers, long maxBytes) {
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            headers.forEach(builder::addHeader);
        }
        try {
            Response response = client.newCall(builder.get().build()).execute();
            if (!response.isSuccessful()) {
                String body = response.body() != null ? response.body().string() : "";
                response.close();
                throw new ServiceException("网络请求失败: " + response.code() + " " + body);
            }
            ResponseBody responseBody = response.body();
            String contentType = response.header("Content-Type");
            String disposition = response.header("Content-Disposition");
            String fileName = resolveFileName(disposition, url);
            String etag = response.header("ETag");
            String lastModified = response.header("Last-Modified");
            Long contentLength = parseContentLength(response.header("Content-Length"));
            if (maxBytes > 0 && contentLength != null && contentLength > maxBytes) {
                response.close();
                throw new ServiceException("文件大小超过限制: " + maxBytes + " bytes");
            }
            InputStream bodyStream = responseBody == null
                    ? InputStream.nullInputStream()
                    : wrapWithLimit(responseBody.byteStream(), maxBytes);
            return new HttpFetchStream(response, bodyStream, contentType, fileName, etag, lastModified, contentLength);
        } catch (IOException e) {
            throw new ServiceException("网络请求失败: " + e.getMessage());
        }
    }

    private HttpFetchResponse doGet(String url, Map<String, String> headers, long maxBytes) {
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            headers.forEach(builder::addHeader);
        }
        try (Response response = client.newCall(builder.get().build()).execute()) {
            if (!response.isSuccessful()) {
                String body = response.body() != null ? response.body().string() : "";
                throw new ServiceException("网络请求失败: " + response.code() + " " + body);
            }
            String contentType = response.header("Content-Type");
            String disposition = response.header("Content-Disposition");
            String fileName = resolveFileName(disposition, url);
            String etag = response.header("ETag");
            String lastModified = response.header("Last-Modified");
            Long contentLength = parseContentLength(response.header("Content-Length"));
            if (maxBytes > 0 && contentLength != null && contentLength > maxBytes) {
                throw new ServiceException("文件大小超过限制: " + maxBytes + " bytes");
            }

            byte[] bytes;
            if (response.body() == null) {
                bytes = new byte[0];
            } else if (maxBytes > 0) {
                bytes = readWithLimit(response.body().byteStream(), maxBytes);
            } else {
                bytes = response.body().bytes();
            }
            return new HttpFetchResponse(bytes, contentType, fileName, etag, lastModified, contentLength);
        } catch (IOException e) {
            throw new ServiceException("网络请求失败: " + e.getMessage());
        }
    }

    public HttpHeadResponse head(String url, Map<String, String> headers) {
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            headers.forEach(builder::addHeader);
        }
        try (Response response = client.newCall(builder.head().build()).execute()) {
            if (!response.isSuccessful()) {
                throw new ServiceException("网络请求失败: " + response.code());
            }
            String contentType = response.header("Content-Type");
            String disposition = response.header("Content-Disposition");
            String fileName = resolveFileName(disposition, url);
            String etag = response.header("ETag");
            String lastModified = response.header("Last-Modified");
            Long contentLength = parseContentLength(response.header("Content-Length"));
            return new HttpHeadResponse(etag, lastModified, contentType, contentLength, fileName);
        } catch (IOException e) {
            throw new ServiceException("网络请求失败: " + e.getMessage());
        }
    }

    private String resolveFileName(String disposition, String url) {
        if (disposition != null) {
            String[] parts = disposition.split(";");
            for (String part : parts) {
                String trimmed = part.trim();
                if (trimmed.startsWith("filename=")) {
                    String raw = trimmed.substring("filename=".length()).trim();
                    if (raw.startsWith("\"") && raw.endsWith("\"") && raw.length() > 1) {
                        raw = raw.substring(1, raw.length() - 1);
                    }
                    return decode(raw);
                }
            }
        }
        try {
            URL parsed = new URL(url);
            String path = parsed.getPath();
            if (path == null || path.isBlank()) {
                return null;
            }
            int idx = path.lastIndexOf('/');
            return idx >= 0 ? path.substring(idx + 1) : path;
        } catch (Exception e) {
            return null;
        }
    }

    private String decode(String value) {
        try {
            return java.net.URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return value;
        }
    }

    private Long parseContentLength(String header) {
        if (header == null) {
            return null;
        }
        try {
            return Long.parseLong(header);
        } catch (NumberFormatException ignore) {
            return null;
        }
    }

    private byte[] readWithLimit(InputStream inputStream, long maxBytes) throws IOException {
        try (InputStream in = inputStream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int len;
            while ((len = in.read(buffer)) != -1) {
                total += len;
                if (maxBytes > 0 && total > maxBytes) {
                    throw new ServiceException("文件大小超过限制: " + maxBytes + " bytes");
                }
                out.write(buffer, 0, len);
            }
            return out.toByteArray();
        }
    }

    private InputStream wrapWithLimit(InputStream inputStream, long maxBytes) {
        if (maxBytes <= 0) {
            return inputStream;
        }
        return new InputStream() {
            private long total;

            @Override
            public int read() throws IOException {
                int value = inputStream.read();
                if (value != -1) {
                    ensureWithinLimit(1);
                }
                return value;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int count = inputStream.read(b, off, len);
                if (count > 0) {
                    ensureWithinLimit(count);
                }
                return count;
            }

            @Override
            public void close() throws IOException {
                inputStream.close();
            }

            private void ensureWithinLimit(int delta) {
                total += delta;
                if (total > maxBytes) {
                    throw new ServiceException("文件大小超过限制: " + maxBytes + " bytes");
                }
            }
        };
    }

    public record HttpFetchResponse(byte[] body,
                                    String contentType,
                                    String fileName,
                                    String etag,
                                    String lastModified,
                                    Long contentLength) {
    }

    public record HttpFetchStream(Response response,
                                  InputStream bodyStream,
                                  String contentType,
                                  String fileName,
                                  String etag,
                                  String lastModified,
                                  Long contentLength) implements AutoCloseable {

        @Override
        public void close() {
            response.close();
        }
    }

    public record HttpHeadResponse(String etag, String lastModified, String contentType, Long contentLength,
                                   String fileName) {
    }
}
```

### 4.11 `knowledge/handler/RemoteFileFetcher.java`（新建）

```java
package org.example.testrag.knowledge.handler;

import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.rag.infra.http.HttpClientHelper;
import org.example.testrag.rag.dto.StoredFileDTO;
import org.example.testrag.rag.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;

/**
 * 远程文件拉取服务
 * 封装远程文件的 HEAD 预检、流式下载、变更检测等逻辑
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RemoteFileFetcher {

    private final HttpClientHelper httpClientHelper;
    private final FileStorageService fileStorageService;

    @Value("${spring.servlet.multipart.max-file-size:50MB}")
    private DataSize maxFileSize;

    /**
     * 流式拉取远程文件并上传到存储（用于文档上传场景）
     */
    public StoredFileDTO fetchAndStore(String bucketName, String url) {
        long maxBytes = maxFileSize.toBytes();
        url = url.trim();
        HttpClientHelper.HttpHeadResponse headResponse = tryHead(url);
        Long headContentLength = headResponse == null ? null : headResponse.contentLength();
        checkSizeLimit(maxBytes, headContentLength);

        try (HttpClientHelper.HttpFetchStream response = httpClientHelper.openStream(url, Map.of(), maxBytes)) {
            String fileName = firstHasText(response.fileName(), headResponse == null ? null : headResponse.fileName(), "remote-file");
            String contentType = firstHasText(response.contentType(), headResponse == null ? null : headResponse.contentType(), null);
            // 部分源站的 Content-Length/HEAD 响应并不可靠，固定长度上传会在字节数不一致时失败
            // 远程导入统一先落临时文件，以实际读取到的字节数作为上传大小
            return uploadViaTemp(bucketName, response.bodyStream(), fileName, contentType, maxBytes);
        }
    }

    /**
     * 流式拉取远程文件并检测变更（用于定时刷新场景）
     * 返回的 RemoteFetchResult 实现了 AutoCloseable，调用方必须用 try-with-resources 管理生命周期
     */
    public RemoteFetchResult fetchIfChanged(String url, String lastEtag, String lastModified,
                                            String lastContentHash, String fallbackFileName) {
        long maxBytes = maxFileSize.toBytes();
        url = url.trim();
        HttpClientHelper.HttpHeadResponse headResponse = tryHead(url);

        if (headResponse != null) {
            checkSizeLimit(maxBytes, headResponse.contentLength());
            String etag = trimOrNull(headResponse.etag());
            String headLastModified = trimOrNull(headResponse.lastModified());
            String previousEtag = trimOrNull(lastEtag);
            boolean etagComparable = StringUtils.hasText(etag) && StringUtils.hasText(previousEtag);
            boolean unchanged = etagComparable
                    ? etag.equals(previousEtag)
                    : StringUtils.hasText(headLastModified) && headLastModified.equals(trimOrNull(lastModified));
            if (unchanged) {
                return RemoteFetchResult.skipped("远程文件未变化", etag, headLastModified, lastContentHash);
            }
        }

        Path tempFile = null;
        try (HttpClientHelper.HttpFetchStream response = httpClientHelper.openStream(url, Map.of(), maxBytes)) {
            tempFile = Files.createTempFile("knowledge-schedule-", ".tmp");
            CopyResult copyResult = copyWithLimitAndDigest(response.bodyStream(), tempFile, maxBytes);
            if (copyResult.size == 0) {
                deleteTempFileQuietly(tempFile);
                throw new ClientException("远程文件内容为空");
            }

            String hash = copyResult.sha256Hex;
            String etag = firstHasText(trimOrNull(response.etag()), headResponse == null ? null : trimOrNull(headResponse.etag()), null);
            String fetchLastModified = firstHasText(trimOrNull(response.lastModified()), headResponse == null ? null : trimOrNull(headResponse.lastModified()), null);

            if (StringUtils.hasText(hash) && hash.equals(trimOrNull(lastContentHash))) {
                deleteTempFileQuietly(tempFile);
                return RemoteFetchResult.skipped("内容哈希未变化", etag, fetchLastModified, hash);
            }

            String fileName = StringUtils.hasText(response.fileName()) ? response.fileName() : fallbackFileName;
            return RemoteFetchResult.changed(tempFile, copyResult.size, response.contentType(), fileName, hash, etag, fetchLastModified);
        } catch (IOException e) {
            deleteTempFileQuietly(tempFile);
            throw new ServiceException("远程文件拉取失败: " + e.getMessage());
        } catch (RuntimeException e) {
            deleteTempFileQuietly(tempFile);
            throw e;
        }
    }

    private HttpClientHelper.HttpHeadResponse tryHead(String url) {
        try {
            return httpClientHelper.head(url, Map.of());
        } catch (Exception e) {
            log.debug("HEAD 获取失败，改为直接下载: {}", url, e);
            return null;
        }
    }

    private void checkSizeLimit(long maxBytes, Long contentLength) {
        if (maxBytes > 0 && contentLength != null && contentLength > maxBytes) {
            throw new ClientException("远程文件大小超过限制: " + maxBytes + " bytes");
        }
    }

    private StoredFileDTO uploadViaTemp(String bucketName, InputStream remoteStream, String fileName,
                                        String contentType, long maxBytes) {
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("knowledge-upload-", ".tmp");
            long size = copyWithLimit(remoteStream, tempFile, maxBytes);
            if (size == 0) {
                throw new ClientException("远程文件内容为空");
            }
            try (InputStream tempInputStream = Files.newInputStream(tempFile)) {
                return fileStorageService.upload(bucketName, tempInputStream, size, fileName, contentType);
            }
        } catch (IOException e) {
            throw new ServiceException("远程文件上传失败: " + e.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException e) {
                    log.warn("删除远程上传临时文件失败: {}", tempFile, e);
                }
            }
        }
    }

    private long copyWithLimit(InputStream inputStream, Path tempFile, long maxBytes) throws IOException {
        long total = 0;
        try (var outputStream = Files.newOutputStream(tempFile)) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = inputStream.read(buffer)) != -1) {
                total += len;
                if (maxBytes > 0 && total > maxBytes) {
                    throw new ClientException("远程文件大小超过限制: " + maxBytes + " bytes");
                }
                outputStream.write(buffer, 0, len);
            }
            return total;
        }
    }

    private CopyResult copyWithLimitAndDigest(InputStream inputStream, Path tempFile, long maxBytes) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (OutputStream outputStream = Files.newOutputStream(tempFile)) {
                byte[] buffer = new byte[8192];
                int len;
                while ((len = inputStream.read(buffer)) != -1) {
                    total += len;
                    if (maxBytes > 0 && total > maxBytes) {
                        throw new ClientException("远程文件大小超过限制: " + maxBytes + " bytes");
                    }
                    outputStream.write(buffer, 0, len);
                    digest.update(buffer, 0, len);
                }
            }
            return new CopyResult(total, hexEncode(digest.digest()));
        } catch (NoSuchAlgorithmException e) {
            throw new ServiceException("SHA-256 算法不可用");
        }
    }

    private record CopyResult(long size, String sha256Hex) {
    }

    private static String hexEncode(byte[] hash) {
        StringBuilder hex = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            String value = Integer.toHexString(0xff & b);
            if (value.length() == 1) {
                hex.append('0');
            }
            hex.append(value);
        }
        return hex.toString();
    }

    private void deleteTempFileQuietly(Path tempFile) {
        if (tempFile != null) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException e) {
                log.warn("删除临时文件失败: {}", tempFile, e);
            }
        }
    }

    private String firstHasText(String... values) {
        for (String v : values) {
            if (StringUtils.hasText(v)) return v;
        }
        return null;
    }

    private String trimOrNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    public static final class RemoteFetchResult implements AutoCloseable {

        private final boolean changed;
        private Path tempFile;
        private final long size;
        private final String contentType;
        private final String fileName;
        private final String contentHash;
        private final String etag;
        private final String lastModified;
        private final String message;

        private RemoteFetchResult(boolean changed, Path tempFile, long size, String contentType,
                                  String fileName, String contentHash, String etag,
                                  String lastModified, String message) {
            this.changed = changed;
            this.tempFile = tempFile;
            this.size = size;
            this.contentType = contentType;
            this.fileName = fileName;
            this.contentHash = contentHash;
            this.etag = etag;
            this.lastModified = lastModified;
            this.message = message;
        }

        public static RemoteFetchResult skipped(String message, String etag, String lastModified, String contentHash) {
            return new RemoteFetchResult(false, null, 0, null, null, contentHash, etag, lastModified, message);
        }

        public static RemoteFetchResult changed(Path tempFile, long size, String contentType, String fileName,
                                                 String contentHash, String etag, String lastModified) {
            return new RemoteFetchResult(true, tempFile, size, contentType, fileName, contentHash, etag, lastModified, null);
        }

        public boolean changed() { return changed; }
        public Path tempFile() { return tempFile; }
        public long size() { return size; }
        public String contentType() { return contentType; }
        public String fileName() { return fileName; }
        public String contentHash() { return contentHash; }
        public String etag() { return etag; }
        public String lastModified() { return lastModified; }
        public String message() { return message; }

        @Override
        public void close() {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException e) {
                    // best-effort cleanup
                }
                tempFile = null;
            }
        }
    }
}
```

### 4.12 `knowledge/schedule/ScheduleLockManager.java`（新建）

```java
package org.example.testrag.knowledge.schedule;

import cn.hutool.core.thread.ThreadFactoryBuilder;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.example.testrag.knowledge.config.KnowledgeScheduleProperties;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentScheduleMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 调度分布式锁管理：基于 DB 行（lock_owner/lock_until）的抢占式锁，配套单线程心跳续约
 * <p>
 * 锁写入与状态写回共用同一 lockToken 校验（见 {@link ScheduleStateManager}），
 * 锁被别的实例抢走后，本实例的所有主表写回都会因 lock_owner 不匹配而静默失败
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduleLockManager {

    private final KnowledgeDocumentScheduleMapper scheduleMapper;
    private final KnowledgeScheduleProperties scheduleProperties;

    private final String instancePrefix = resolveInstancePrefix();
    private final ScheduledExecutorService heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(
            ThreadFactoryBuilder.create()
                    .setNamePrefix("kb_schedule_lock_heartbeat_")
                    .setDaemon(true)
                    .build()
    );

    public ScheduleLockLease tryAcquire(String scheduleId, Date now) {
        ScheduleLockLease lease = new ScheduleLockLease(scheduleId, nextLockToken());
        int updated = scheduleMapper.update(
                Wrappers.lambdaUpdate(KnowledgeDocumentScheduleDO.class)
                        .set(KnowledgeDocumentScheduleDO::getLockOwner, lease.lockToken())
                        .set(KnowledgeDocumentScheduleDO::getLockUntil, computeLockUntil())
                        .eq(KnowledgeDocumentScheduleDO::getId, scheduleId)
                        .and(w -> w.isNull(KnowledgeDocumentScheduleDO::getLockUntil)
                                .or()
                                .lt(KnowledgeDocumentScheduleDO::getLockUntil, now))
        );
        return updated > 0 ? lease : null;
    }

    public boolean renew(ScheduleLockLease lease) {
        if (lease == null) {
            return false;
        }
        return scheduleMapper.update(
                Wrappers.lambdaUpdate(KnowledgeDocumentScheduleDO.class)
                        .set(KnowledgeDocumentScheduleDO::getLockUntil, computeLockUntil())
                        .eq(KnowledgeDocumentScheduleDO::getId, lease.scheduleId())
                        .eq(KnowledgeDocumentScheduleDO::getLockOwner, lease.lockToken())
        ) > 0;
    }

    public boolean release(ScheduleLockLease lease) {
        if (lease == null) {
            return false;
        }
        return scheduleMapper.update(
                Wrappers.lambdaUpdate(KnowledgeDocumentScheduleDO.class)
                        .set(KnowledgeDocumentScheduleDO::getLockOwner, null)
                        .set(KnowledgeDocumentScheduleDO::getLockUntil, null)
                        .eq(KnowledgeDocumentScheduleDO::getId, lease.scheduleId())
                        .eq(KnowledgeDocumentScheduleDO::getLockOwner, lease.lockToken())
        ) > 0;
    }

    public ScheduleLockHeartbeat startHeartbeat(ScheduleLockLease lease) {
        long now = System.currentTimeMillis();
        ScheduleLockHeartbeat heartbeat = new ScheduleLockHeartbeat(lease, now, effectiveLockMillis());
        long intervalMillis = computeHeartbeatIntervalMillis();
        ScheduledFuture<?> future = heartbeatExecutor.scheduleWithFixedDelay(
                () -> doHeartbeat(heartbeat),
                intervalMillis,
                intervalMillis,
                TimeUnit.MILLISECONDS
        );
        heartbeat.bind(future);
        return heartbeat;
    }

    public Date computeLockUntil() {
        return new Date(System.currentTimeMillis() + effectiveLockMillis());
    }

    private void doHeartbeat(ScheduleLockHeartbeat heartbeat) {
        if (heartbeat.isClosed() || heartbeat.isLost()) {
            return;
        }
        try {
            if (renew(heartbeat.lease())) {
                heartbeat.markRenewed();
                return;
            }
            heartbeat.markLost();
            log.warn("定时刷新锁已丢失: scheduleId={}, lockToken={}",
                    heartbeat.lease().scheduleId(), heartbeat.lease().lockToken());
        } catch (Exception e) {
            if (heartbeat.isExpiredWithoutConfirmation()) {
                heartbeat.markLost();
                log.warn("定时刷新锁续约失败且已超过安全窗口: scheduleId={}, lockToken={}",
                        heartbeat.lease().scheduleId(), heartbeat.lease().lockToken(), e);
            } else {
                log.warn("定时刷新锁续约失败，将继续重试: scheduleId={}, lockToken={}",
                        heartbeat.lease().scheduleId(), heartbeat.lease().lockToken(), e);
            }
        }
    }

    private long computeHeartbeatIntervalMillis() {
        long effectiveLockSeconds = effectiveLockSeconds();
        long intervalSeconds = Math.max(5, Math.min(effectiveLockSeconds / 3, 60));
        return intervalSeconds * 1000;
    }

    private long effectiveLockMillis() {
        return effectiveLockSeconds() * 1000;
    }

    private long effectiveLockSeconds() {
        return Math.max(scheduleProperties.getLockSeconds(), 60L);
    }

    private String nextLockToken() {
        return instancePrefix + ":" + UUID.randomUUID();
    }

    private static String resolveInstancePrefix() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "unknown";
        }
        return "kb-schedule-" + host + "-" + UUID.randomUUID();
    }

    @PreDestroy
    public void shutdown() {
        heartbeatExecutor.shutdownNow();
    }

    public static final class ScheduleLockHeartbeat implements AutoCloseable {

        private final ScheduleLockLease lease;
        private final long lockTtlMillis;
        private final AtomicBoolean lost = new AtomicBoolean(false);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicLong lastConfirmedAt = new AtomicLong();
        private volatile ScheduledFuture<?> future;

        private ScheduleLockHeartbeat(ScheduleLockLease lease, long startAt, long lockTtlMillis) {
            this.lease = lease;
            this.lockTtlMillis = lockTtlMillis;
            this.lastConfirmedAt.set(startAt);
        }

        private void bind(ScheduledFuture<?> future) {
            this.future = future;
        }

        public ScheduleLockLease lease() {
            return lease;
        }

        public boolean isLost() {
            return lost.get();
        }

        private boolean isClosed() {
            return closed.get();
        }

        private void markRenewed() {
            lastConfirmedAt.set(System.currentTimeMillis());
        }

        private boolean isExpiredWithoutConfirmation() {
            return System.currentTimeMillis() - lastConfirmedAt.get() >= lockTtlMillis;
        }

        private void markLost() {
            if (lost.compareAndSet(false, true)) {
                ScheduledFuture<?> scheduledFuture = future;
                if (scheduledFuture != null) {
                    scheduledFuture.cancel(false);
                }
            }
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                ScheduledFuture<?> scheduledFuture = future;
                if (scheduledFuture != null) {
                    scheduledFuture.cancel(false);
                }
            }
        }
    }
}
```

### 4.13 `knowledge/schedule/ScheduleStateContext.java`（新建）

```java
package org.example.testrag.knowledge.schedule;

import lombok.Builder;
import lombok.Getter;

import java.util.Date;

@Getter
@Builder
public class ScheduleStateContext {

    private final String scheduleId;
    private final String execId;
    private final String cronExpr;
    private final Date startTime;
    private final Date nextRunTime;
}
```

### 4.14 `knowledge/schedule/ScheduleStateManager.java`（新建）

```java
package org.example.testrag.knowledge.schedule;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleExecDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentScheduleExecMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentScheduleMapper;
import org.example.testrag.knowledge.enums.ScheduleRunStatus;
import org.example.testrag.knowledge.handler.RemoteFileFetcher;
import org.example.testrag.rag.dto.StoredFileDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Date;

/**
 * 调度状态写回器：主表所有写回都带 lock_owner 条件（updateScheduleIfOwned）
 * <p>
 * 锁失效后主表写回会失败（返回 false），此时只在执行记录上追加"（调度锁已失效，未写回调度状态）"备注，
 * 保证执行记录始终留痕而主表不被脏写
 */
@Component
@RequiredArgsConstructor
public class ScheduleStateManager {

    private static final String LEASE_LOST_NOTE = "（调度锁已失效，未写回调度状态）";

    private final KnowledgeDocumentScheduleMapper scheduleMapper;
    private final KnowledgeDocumentScheduleExecMapper execMapper;

    public boolean markSkippedIfOwned(ScheduleLockLease lease,
                                      ScheduleStateContext ctx,
                                      RemoteFileFetcher.RemoteFetchResult fetchResult) {
        boolean scheduleUpdated = updateScheduleIfOwned(
                lease,
                Wrappers.lambdaUpdate(KnowledgeDocumentScheduleDO.class)
                        .set(KnowledgeDocumentScheduleDO::getCronExpr, ctx.getCronExpr())
                        .set(KnowledgeDocumentScheduleDO::getLastRunTime, ctx.getStartTime())
                        .set(KnowledgeDocumentScheduleDO::getNextRunTime, ctx.getNextRunTime())
                        .set(KnowledgeDocumentScheduleDO::getLastStatus, ScheduleRunStatus.SKIPPED.getCode())
                        .set(KnowledgeDocumentScheduleDO::getLastError, fetchResult.message())
                        .set(KnowledgeDocumentScheduleDO::getLastEtag, fetchResult.etag())
                        .set(KnowledgeDocumentScheduleDO::getLastModified, fetchResult.lastModified())
                        .set(KnowledgeDocumentScheduleDO::getLastContentHash, fetchResult.contentHash())
        );

        if (ctx.getExecId() != null) {
            KnowledgeDocumentScheduleExecDO execUpdate = new KnowledgeDocumentScheduleExecDO();
            execUpdate.setId(ctx.getExecId());
            execUpdate.setStatus(ScheduleRunStatus.SKIPPED.getCode());
            execUpdate.setMessage(withLeaseNote(fetchResult.message(), scheduleUpdated));
            execUpdate.setEndTime(new Date());
            execUpdate.setContentHash(fetchResult.contentHash());
            execUpdate.setEtag(fetchResult.etag());
            execUpdate.setLastModified(fetchResult.lastModified());
            execMapper.updateById(execUpdate);
        }
        return scheduleUpdated;
    }

    public boolean markSkippedIfOwned(ScheduleLockLease lease, ScheduleStateContext ctx, String message) {
        boolean scheduleUpdated = updateScheduleIfOwned(
                lease,
                Wrappers.lambdaUpdate(KnowledgeDocumentScheduleDO.class)
                        .set(KnowledgeDocumentScheduleDO::getCronExpr, ctx.getCronExpr())
                        .set(KnowledgeDocumentScheduleDO::getLastRunTime, ctx.getStartTime())
                        .set(KnowledgeDocumentScheduleDO::getNextRunTime, ctx.getNextRunTime())
                        .set(KnowledgeDocumentScheduleDO::getLastStatus, ScheduleRunStatus.SKIPPED.getCode())
                        .set(KnowledgeDocumentScheduleDO::getLastError, message)
        );

        if (ctx.getExecId() != null) {
            KnowledgeDocumentScheduleExecDO execUpdate = KnowledgeDocumentScheduleExecDO.builder()
                    .id(ctx.getExecId())
                    .status(ScheduleRunStatus.SKIPPED.getCode())
                    .message(withLeaseNote(message, scheduleUpdated))
                    .endTime(new Date())
                    .build();
            execMapper.updateById(execUpdate);
        }
        return scheduleUpdated;
    }

    public boolean markSuccessIfOwned(ScheduleLockLease lease,
                                      ScheduleStateContext ctx,
                                      RemoteFileFetcher.RemoteFetchResult fetchResult,
                                      StoredFileDTO stored) {
        Date endTime = new Date();
        boolean scheduleUpdated = updateScheduleIfOwned(
                lease,
                Wrappers.lambdaUpdate(KnowledgeDocumentScheduleDO.class)
                        .set(KnowledgeDocumentScheduleDO::getCronExpr, ctx.getCronExpr())
                        .set(KnowledgeDocumentScheduleDO::getLastRunTime, ctx.getStartTime())
                        .set(KnowledgeDocumentScheduleDO::getNextRunTime, ctx.getNextRunTime())
                        .set(KnowledgeDocumentScheduleDO::getLastSuccessTime, endTime)
                        .set(KnowledgeDocumentScheduleDO::getLastStatus, ScheduleRunStatus.SUCCESS.getCode())
                        .set(KnowledgeDocumentScheduleDO::getLastError, null)
                        .set(KnowledgeDocumentScheduleDO::getLastEtag, fetchResult.etag())
                        .set(KnowledgeDocumentScheduleDO::getLastModified, fetchResult.lastModified())
                        .set(KnowledgeDocumentScheduleDO::getLastContentHash, fetchResult.contentHash())
        );

        if (ctx.getExecId() != null) {
            KnowledgeDocumentScheduleExecDO execUpdate = KnowledgeDocumentScheduleExecDO.builder()
                    .id(ctx.getExecId())
                    .status(ScheduleRunStatus.SUCCESS.getCode())
                    .message(withLeaseNote("刷新成功", scheduleUpdated))
                    .endTime(endTime)
                    .fileName(stored.getOriginalFilename())
                    .fileSize(stored.getSize())
                    .contentHash(fetchResult.contentHash())
                    .etag(fetchResult.etag())
                    .lastModified(fetchResult.lastModified())
                    .build();
            execMapper.updateById(execUpdate);
        }
        return scheduleUpdated;
    }

    public boolean markFailedIfOwned(ScheduleLockLease lease, ScheduleStateContext ctx, String errorMessage) {
        String truncatedErrorMessage = truncate(errorMessage);
        boolean scheduleUpdated = updateScheduleIfOwned(
                lease,
                Wrappers.lambdaUpdate(KnowledgeDocumentScheduleDO.class)
                        .set(KnowledgeDocumentScheduleDO::getCronExpr, ctx.getCronExpr())
                        .set(KnowledgeDocumentScheduleDO::getLastRunTime, ctx.getStartTime())
                        .set(KnowledgeDocumentScheduleDO::getNextRunTime, ctx.getNextRunTime())
                        .set(KnowledgeDocumentScheduleDO::getLastStatus, ScheduleRunStatus.FAILED.getCode())
                        .set(KnowledgeDocumentScheduleDO::getLastError, truncatedErrorMessage)
        );

        if (ctx.getExecId() != null) {
            KnowledgeDocumentScheduleExecDO execUpdate = new KnowledgeDocumentScheduleExecDO();
            execUpdate.setId(ctx.getExecId());
            execUpdate.setStatus(ScheduleRunStatus.FAILED.getCode());
            execUpdate.setMessage(withLeaseNote(truncatedErrorMessage, scheduleUpdated));
            execUpdate.setEndTime(new Date());
            execMapper.updateById(execUpdate);
        }
        return scheduleUpdated;
    }

    public boolean disableIfOwned(ScheduleLockLease lease, String reason) {
        return updateScheduleIfOwned(
                lease,
                Wrappers.lambdaUpdate(KnowledgeDocumentScheduleDO.class)
                        .set(KnowledgeDocumentScheduleDO::getEnabled, 0)
                        .set(KnowledgeDocumentScheduleDO::getNextRunTime, null)
                        .set(KnowledgeDocumentScheduleDO::getLastStatus, ScheduleRunStatus.FAILED.getCode())
                        .set(KnowledgeDocumentScheduleDO::getLastError, truncate(reason))
        );
    }

    public void markLeaseLost(ScheduleStateContext ctx, String stage) {
        if (ctx == null || ctx.getExecId() == null) {
            return;
        }
        String message = "调度锁已失效，终止执行";
        if (StringUtils.hasText(stage)) {
            message += ": " + stage;
        }
        KnowledgeDocumentScheduleExecDO execUpdate = new KnowledgeDocumentScheduleExecDO();
        execUpdate.setId(ctx.getExecId());
        execUpdate.setStatus(ScheduleRunStatus.FAILED.getCode());
        execUpdate.setMessage(truncate(message));
        execUpdate.setEndTime(new Date());
        execMapper.updateById(execUpdate);
    }

    public void markSuccessExecOnly(ScheduleStateContext ctx,
                                    StoredFileDTO stored,
                                    String contentHash,
                                    String etag,
                                    String lastModified,
                                    String message) {
        if (ctx == null || ctx.getExecId() == null) {
            return;
        }
        KnowledgeDocumentScheduleExecDO execUpdate = KnowledgeDocumentScheduleExecDO.builder()
                .id(ctx.getExecId())
                .status(ScheduleRunStatus.SUCCESS.getCode())
                .message(truncate(message))
                .endTime(new Date())
                .fileName(stored != null ? stored.getOriginalFilename() : null)
                .fileSize(stored != null ? stored.getSize() : null)
                .contentHash(contentHash)
                .etag(etag)
                .lastModified(lastModified)
                .build();
        execMapper.updateById(execUpdate);
    }

    private boolean updateScheduleIfOwned(ScheduleLockLease lease,
                                          LambdaUpdateWrapper<KnowledgeDocumentScheduleDO> updateWrapper) {
        if (lease == null || updateWrapper == null) {
            return false;
        }
        updateWrapper.eq(KnowledgeDocumentScheduleDO::getId, lease.scheduleId())
                .eq(KnowledgeDocumentScheduleDO::getLockOwner, lease.lockToken());
        return scheduleMapper.update(updateWrapper) > 0;
    }

    private String withLeaseNote(String message, boolean scheduleUpdated) {
        if (scheduleUpdated) {
            return truncate(message);
        }
        String baseMessage = StringUtils.hasText(message) ? message.trim() : "执行完成";
        return truncate(baseMessage + LEASE_LOST_NOTE);
    }

    private String truncate(String value) {
        if (!StringUtils.hasText(value)) {
            return value;
        }
        String trimmed = value.trim();
        if (trimmed.length() <= 512) {
            return trimmed;
        }
        return trimmed.substring(0, 512);
    }
}
```

### 4.15 `knowledge/schedule/DocumentStatusHelper.java`（新建）

```java
package org.example.testrag.knowledge.schedule;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.enums.DocumentStatus;
import org.example.testrag.rag.dto.StoredFileDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;

/**
 * 文档状态助手：调度链路专用的文档状态条件更新
 * <p>
 * 全部走条件 UPDATE（eq/ne 状态前置），与手动触发分块（MQ 链路）天然互斥
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentStatusHelper {

    private static final String SYSTEM_USER = "system";

    private final KnowledgeDocumentMapper documentMapper;

    public boolean tryMarkRunning(String docId) {
        // Wrapper 更新不触发 updateTime 自动填充, 显式刷新, 使卡死恢复以分块开始时刻为基准
        return documentMapper.update(
                Wrappers.lambdaUpdate(KnowledgeDocumentDO.class)
                        .set(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
                        .set(KnowledgeDocumentDO::getUpdatedBy, SYSTEM_USER)
                        .set(KnowledgeDocumentDO::getUpdateTime, new Date())
                        .eq(KnowledgeDocumentDO::getId, docId)
                        .eq(KnowledgeDocumentDO::getDeleted, 0)
                        .eq(KnowledgeDocumentDO::getEnabled, 1)
                        .ne(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
        ) > 0;
    }

    public void markFailedIfRunning(String docId) {
        documentMapper.update(
                Wrappers.lambdaUpdate(KnowledgeDocumentDO.class)
                        .set(KnowledgeDocumentDO::getStatus, DocumentStatus.FAILED.getCode())
                        .set(KnowledgeDocumentDO::getUpdatedBy, SYSTEM_USER)
                        .eq(KnowledgeDocumentDO::getId, docId)
                        .eq(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
        );
    }

    public void applyRefreshedFileMetadata(String docId, StoredFileDTO stored) {
        KnowledgeDocumentDO update = KnowledgeDocumentDO.builder()
                .id(docId)
                .docName(stored.getOriginalFilename())
                .fileUrl(stored.getUrl())
                .fileType(stored.getDetectedType())
                .fileSize(stored.getSize())
                .updatedBy(SYSTEM_USER)
                .build();
        int updated = documentMapper.updateById(update);
        if (updated == 0) {
            throw new ClientException("文档不存在");
        }
    }

    public StuckRecoveryResult recoverStuckRunning(long timeoutMinutes) {
        long safeTimeout = Math.max(timeoutMinutes, 10);
        Date threshold = new Date(System.currentTimeMillis() - safeTimeout * 60 * 1000);

        List<String> stuckDocIds = documentMapper.selectList(
                Wrappers.lambdaQuery(KnowledgeDocumentDO.class)
                        .select(KnowledgeDocumentDO::getId)
                        .eq(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
                        .eq(KnowledgeDocumentDO::getEnabled, 1)
                        .lt(KnowledgeDocumentDO::getUpdateTime, threshold)
        ).stream().map(KnowledgeDocumentDO::getId).toList();

        if (stuckDocIds.isEmpty()) {
            return new StuckRecoveryResult(List.of(), 0);
        }

        int updated = documentMapper.update(
                Wrappers.lambdaUpdate(KnowledgeDocumentDO.class)
                        .set(KnowledgeDocumentDO::getStatus, DocumentStatus.FAILED.getCode())
                        .set(KnowledgeDocumentDO::getUpdatedBy, SYSTEM_USER)
                        .in(KnowledgeDocumentDO::getId, stuckDocIds)
                        .eq(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
        );

        if (updated != stuckDocIds.size()) {
            log.warn("卡死文档恢复时部分候选状态已变化: 候选 {} 个, 实际重置 {} 个",
                    stuckDocIds.size(), updated);
        }

        return new StuckRecoveryResult(stuckDocIds, updated);
    }

    public record StuckRecoveryResult(List<String> stuckDocIds, int actualRecovered) {
    }
}
```

### 4.16 `knowledge/schedule/ScheduleRefreshProcessor.java`（新建）

```java
package org.example.testrag.knowledge.schedule;

import org.example.testrag.common.context.LoginUser;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleExecDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentScheduleExecMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentScheduleMapper;
import org.example.testrag.knowledge.enums.DocumentStatus;
import org.example.testrag.knowledge.enums.ScheduleRunStatus;
import org.example.testrag.knowledge.enums.SourceType;
import org.example.testrag.knowledge.handler.RemoteFileFetcher;
import org.example.testrag.knowledge.service.impl.KnowledgeDocumentServiceImpl;
import org.example.testrag.rag.dto.StoredFileDTO;
import org.example.testrag.rag.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.nio.file.Files;
import java.util.Date;

/**
 * 定时刷新执行器：单个调度任务的完整生命周期
 * <p>
 * 阶段机（Phase）：INIT → DOC_OCCUPIED（抢到文档运行权）→ CHUNK_STARTED → CHUNK_COMPLETED
 * → FILE_SWITCHED（文件元数据已切换）。异常清理严格按阶段判断：
 * 未完成 CHUNK_COMPLETED 则清掉新上传的文件；已到 FILE_SWITCHED 则清掉旧文件；
 * 中间地带（分块完成但元数据未切换）保留新文件并告警，不做自动清理
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduleRefreshProcessor {

    private static final String SYSTEM_USER = "system";

    private final KnowledgeDocumentScheduleMapper scheduleMapper;
    private final KnowledgeDocumentScheduleExecMapper execMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KnowledgeDocumentServiceImpl documentService;
    private final FileStorageService fileStorageService;
    private final RemoteFileFetcher remoteFileFetcher;

    private final ScheduleLockManager lockManager;
    private final ScheduleStateManager stateManager;
    private final DocumentStatusHelper documentStatusHelper;

    public void process(ScheduleLockLease lease) {
        if (lease == null) {
            return;
        }
        String scheduleId = lease.scheduleId();
        Date startTime = new Date();
        if (shouldAbortForLeaseLoss(lease, null, "任务启动")) {
            log.info("定时刷新任务启动时已失去锁，跳过执行: scheduleId={}, lockToken={}",
                    lease.scheduleId(), lease.lockToken());
            return;
        }

        ScheduleLockManager.ScheduleLockHeartbeat heartbeat;
        try {
            heartbeat = lockManager.startHeartbeat(lease);
        } catch (Exception e) {
            log.error("定时刷新启动锁心跳失败，释放锁并终止执行: scheduleId={}, lockToken={}",
                    lease.scheduleId(), lease.lockToken(), e);
            boolean released = lockManager.release(lease);
            if (!released) {
                log.warn("定时刷新启动锁心跳失败且释放锁失败: scheduleId={}, lockToken={}",
                        lease.scheduleId(), lease.lockToken());
            }
            return;
        }
        RefreshRunState state = new RefreshRunState();
        try {
            KnowledgeDocumentScheduleDO schedule = scheduleMapper.selectById(scheduleId);
            if (schedule == null) {
                return;
            }

            state.document = documentMapper.selectById(schedule.getDocId());
            if (state.document == null || (state.document.getDeleted() != null && state.document.getDeleted() == 1)) {
                disableIfOwnedOrMarkLeaseLost(lease, state, "文档不存在或已删除", "禁用调度: 文档不存在或已删除");
                return;
            }
            if (state.document.getEnabled() != null && state.document.getEnabled() == 0) {
                disableIfOwnedOrMarkLeaseLost(lease, state, "文档已禁用", "禁用调度: 文档已禁用");
                return;
            }

            String cron = state.document.getScheduleCron();
            boolean enabled = state.document.getScheduleEnabled() != null && state.document.getScheduleEnabled() == 1;
            if (!StringUtils.hasText(cron) || !SourceType.URL.getValue().equalsIgnoreCase(state.document.getSourceType())) {
                enabled = false;
            }

            schedule.setCronExpr(cron);
            Date nextRunTime;
            if (enabled) {
                try {
                    nextRunTime = CronScheduleHelper.nextRunTime(cron, startTime);
                } catch (IllegalArgumentException e) {
                    disableIfOwnedOrMarkLeaseLost(lease, state, "定时表达式不合法", "禁用调度: 定时表达式不合法");
                    return;
                }
                if (nextRunTime == null) {
                    disableIfOwnedOrMarkLeaseLost(lease, state, "无法计算下次执行时间", "禁用调度: 无法计算下次执行时间");
                    return;
                }
            } else {
                disableIfOwnedOrMarkLeaseLost(lease, state, "定时已关闭", "禁用调度: 定时已关闭");
                return;
            }

            KnowledgeDocumentScheduleExecDO exec = KnowledgeDocumentScheduleExecDO.builder()
                    .scheduleId(scheduleId)
                    .docId(state.document.getId())
                    .kbId(state.document.getKbId())
                    .status(ScheduleRunStatus.RUNNING.getCode())
                    .startTime(startTime)
                    .build();
            execMapper.insert(exec);

            state.ctx = ScheduleStateContext.builder()
                    .scheduleId(schedule.getId())
                    .execId(exec.getId())
                    .cronExpr(schedule.getCronExpr())
                    .startTime(startTime)
                    .nextRunTime(nextRunTime)
                    .build();

            try (RemoteFileFetcher.RemoteFetchResult fetchResult = remoteFileFetcher.fetchIfChanged(
                    state.document.getSourceLocation(),
                    schedule.getLastEtag(),
                    schedule.getLastModified(),
                    schedule.getLastContentHash(),
                    state.document.getDocName()
            )) {
                state.fetch = FetchSnapshot.from(fetchResult);

                if (!fetchResult.changed()) {
                    markSkippedIfOwnedOrMarkLeaseLost(lease, state, fetchResult, "远程文件未变化");
                    return;
                }

                if (DocumentStatus.RUNNING.getCode().equals(state.document.getStatus())) {
                    markSkippedIfOwnedOrMarkLeaseLost(lease, state, "文档正在分块中，跳过本次调度", "文档占用中，跳过调度");
                    return;
                }

                if (shouldAbortForLeaseLoss(lease, heartbeat, "领取文档运行权")) {
                    state.leaseLost = true;
                    stateManager.markLeaseLost(state.ctx, "领取文档运行权");
                    return;
                }
                if (!documentStatusHelper.tryMarkRunning(state.document.getId())) {
                    markSkippedIfOwnedOrMarkLeaseLost(lease, state, "文档正在分块中，跳过本次调度", "文档运行权争抢失败");
                    return;
                }
                state.phase = Phase.DOC_OCCUPIED;

                KnowledgeBaseDO kbDO = kbMapper.selectById(state.document.getKbId());
                if (kbDO == null) {
                    throw new ClientException("知识库不存在");
                }

                state.oldFileUrl = state.document.getFileUrl();
                try (InputStream tempIn = Files.newInputStream(fetchResult.tempFile())) {
                    state.stored = fileStorageService.upload(
                            kbDO.getCollectionName(),
                            tempIn,
                            fetchResult.size(),
                            fetchResult.fileName(),
                            fetchResult.contentType()
                    );
                }

                KnowledgeDocumentDO runtimeDoc = documentMapper.selectById(state.document.getId());
                if (runtimeDoc == null) {
                    throw new ClientException("文档不存在");
                }
                runtimeDoc.setDocName(state.stored.getOriginalFilename());
                runtimeDoc.setFileUrl(state.stored.getUrl());
                runtimeDoc.setFileType(state.stored.getDetectedType());
                runtimeDoc.setFileSize(state.stored.getSize());
                runtimeDoc.setUpdatedBy(SYSTEM_USER);

                if (shouldAbortForLeaseLoss(lease, heartbeat, "执行文档分块")) {
                    state.leaseLost = true;
                    stateManager.markLeaseLost(state.ctx, "执行文档分块");
                    return;
                }
                state.phase = Phase.CHUNK_STARTED;
                UserContext.set(LoginUser.builder().username(SYSTEM_USER).build());
                try {
                    documentService.chunkDocument(runtimeDoc);
                } finally {
                    UserContext.clear();
                }

                KnowledgeDocumentDO latest = documentMapper.selectById(state.document.getId());
                if (latest == null || !DocumentStatus.SUCCESS.getCode().equals(latest.getStatus())) {
                    markFailedIfOwnedOrMarkLeaseLost(lease, state, "分块失败", "分块失败写回调度状态");
                    return;
                }

                state.phase = Phase.CHUNK_COMPLETED;
                documentStatusHelper.applyRefreshedFileMetadata(state.document.getId(), state.stored);
                state.phase = Phase.FILE_SWITCHED;

                markSuccessIfOwnedOrMarkLeaseLost(lease, state, fetchResult, "刷新成功写回调度状态");
            }
        } catch (Exception e) {
            log.error("定时刷新失败: scheduleId={}, docId={}, kbId={}",
                    scheduleId,
                    state.document != null ? state.document.getId() : null,
                    state.document != null ? state.document.getKbId() : null,
                    e);
            if (state.phase != Phase.FILE_SWITCHED) {
                if (state.hasDocumentOccupied()) {
                    documentStatusHelper.markFailedIfRunning(state.document.getId());
                }
                if (state.ctx != null) {
                    markFailedIfOwnedOrMarkLeaseLost(lease, state, e.getMessage(), "异常失败写回调度状态");
                }
            } else if (state.ctx != null) {
                stateManager.markSuccessExecOnly(
                        state.ctx,
                        state.stored,
                        state.fetch != null ? state.fetch.contentHash() : null,
                        state.fetch != null ? state.fetch.etag() : null,
                        state.fetch != null ? state.fetch.lastModified() : null,
                        "刷新成功（调度状态写回失败）"
                );
                log.error("定时刷新已完成文档切换，但写回调度状态失败: scheduleId={}, lockToken={}",
                        lease.scheduleId(), lease.lockToken(), e);
            }
        } finally {
            heartbeat.close();
            if (state.leaseLost && state.phase == Phase.DOC_OCCUPIED && state.document != null) {
                documentStatusHelper.markFailedIfRunning(state.document.getId());
            }
            if (state.phase == Phase.FILE_SWITCHED) {
                deleteOldFileQuietly(state.oldFileUrl, state.stored != null ? state.stored.getUrl() : null);
            } else if (state.stored != null && state.phase.ordinal() < Phase.CHUNK_COMPLETED.ordinal()) {
                deleteOldFileQuietly(state.stored.getUrl(), null);
            } else if (state.stored != null) {
                log.warn("定时刷新分块已完成但未完成文件元数据切换，保留新文件待后续处理: scheduleId={}, docId={}, fileUrl={}",
                        scheduleId, state.document != null ? state.document.getId() : null, state.stored.getUrl());
            }
            boolean released = lockManager.release(lease);
            if (!released && !state.leaseLost && !heartbeat.isLost()) {
                log.warn("定时刷新释放锁失败: scheduleId={}, lockToken={}",
                        lease.scheduleId(), lease.lockToken());
            }
        }
    }

    private void disableIfOwnedOrMarkLeaseLost(ScheduleLockLease lease,
                                               RefreshRunState state,
                                               String reason,
                                               String logStage) {
        if (!stateManager.disableIfOwned(lease, reason)) {
            state.leaseLost = true;
            logScheduleStateWriteSkipped(lease, logStage);
        }
    }

    private void markSkippedIfOwnedOrMarkLeaseLost(ScheduleLockLease lease,
                                                   RefreshRunState state,
                                                   RemoteFileFetcher.RemoteFetchResult fetchResult,
                                                   String logStage) {
        if (!stateManager.markSkippedIfOwned(lease, state.ctx, fetchResult)) {
            state.leaseLost = true;
            logScheduleStateWriteSkipped(lease, logStage);
        }
    }

    private void markSkippedIfOwnedOrMarkLeaseLost(ScheduleLockLease lease,
                                                   RefreshRunState state,
                                                   String message,
                                                   String logStage) {
        if (!stateManager.markSkippedIfOwned(lease, state.ctx, message)) {
            state.leaseLost = true;
            logScheduleStateWriteSkipped(lease, logStage);
        }
    }

    private void markFailedIfOwnedOrMarkLeaseLost(ScheduleLockLease lease,
                                                  RefreshRunState state,
                                                  String message,
                                                  String logStage) {
        if (!stateManager.markFailedIfOwned(lease, state.ctx, message)) {
            state.leaseLost = true;
            logScheduleStateWriteSkipped(lease, logStage);
        }
    }

    private void markSuccessIfOwnedOrMarkLeaseLost(ScheduleLockLease lease,
                                                   RefreshRunState state,
                                                   RemoteFileFetcher.RemoteFetchResult fetchResult,
                                                   String logStage) {
        if (!stateManager.markSuccessIfOwned(lease, state.ctx, fetchResult, state.stored)) {
            state.leaseLost = true;
            logScheduleStateWriteSkipped(lease, logStage);
        }
    }

    private boolean shouldAbortForLeaseLoss(ScheduleLockLease lease,
                                            ScheduleLockManager.ScheduleLockHeartbeat heartbeat,
                                            String stage) {
        if (heartbeat != null && heartbeat.isLost()) {
            log.warn("定时刷新锁已丢失，停止继续执行: scheduleId={}, stage={}, lockToken={}",
                    lease.scheduleId(), stage, lease.lockToken());
            return true;
        }
        try {
            boolean renewed = lockManager.renew(lease);
            if (!renewed) {
                log.warn("定时刷新锁续约失败，停止继续执行: scheduleId={}, stage={}, lockToken={}",
                        lease.scheduleId(), stage, lease.lockToken());
            }
            return !renewed;
        } catch (Exception e) {
            log.warn("定时刷新锁续约异常，停止继续执行: scheduleId={}, stage={}, lockToken={}",
                    lease.scheduleId(), stage, lease.lockToken(), e);
            return true;
        }
    }

    private void logScheduleStateWriteSkipped(ScheduleLockLease lease, String stage) {
        log.warn("定时刷新锁已失效，未写回调度主状态: scheduleId={}, stage={}, lockToken={}",
                lease.scheduleId(), stage, lease.lockToken());
    }

    private void deleteOldFileQuietly(String oldFileUrl, String newFileUrl) {
        if (!StringUtils.hasText(oldFileUrl) || oldFileUrl.equals(newFileUrl)) {
            return;
        }
        try {
            fileStorageService.deleteByUrl(oldFileUrl);
        } catch (Exception e) {
            log.warn("定时刷新文件清理失败: {}", oldFileUrl, e);
        }
    }

    private enum Phase {
        INIT,
        DOC_OCCUPIED,
        CHUNK_STARTED,
        CHUNK_COMPLETED,
        FILE_SWITCHED
    }

    private static final class RefreshRunState {

        private KnowledgeDocumentDO document;
        private ScheduleStateContext ctx;
        private String oldFileUrl;
        private StoredFileDTO stored;
        private boolean leaseLost;
        private Phase phase = Phase.INIT;
        private FetchSnapshot fetch;

        private boolean hasDocumentOccupied() {
            return phase.ordinal() >= Phase.DOC_OCCUPIED.ordinal();
        }
    }

    private record FetchSnapshot(String contentHash, String etag, String lastModified) {

        private static FetchSnapshot from(RemoteFileFetcher.RemoteFetchResult fetchResult) {
            if (fetchResult == null) {
                return null;
            }
            return new FetchSnapshot(fetchResult.contentHash(), fetchResult.etag(), fetchResult.lastModified());
        }
    }
}
```

### 4.17 `knowledge/schedule/KnowledgeDocumentScheduleJob.java`（新建）

```java
package org.example.testrag.knowledge.schedule;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.example.testrag.knowledge.config.KnowledgeScheduleProperties;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentScheduleMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 知识库文档定时刷新任务
 * <p>
 * scan 只负责"找到期任务 + 抢锁 + 投递线程池"，执行全部下沉到 {@link ScheduleRefreshProcessor}；
 * 抢锁失败（被其它实例持有）直接跳过，等下个扫描周期
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeDocumentScheduleJob {

    private final KnowledgeDocumentScheduleMapper scheduleMapper;
    private final Executor knowledgeChunkExecutor;
    private final KnowledgeScheduleProperties scheduleProperties;
    private final ScheduleLockManager lockManager;
    private final ScheduleRefreshProcessor scheduleRefreshProcessor;
    private final DocumentStatusHelper documentStatusHelper;

    /**
     * 恢复长时间卡在 RUNNING 状态的文档（进程崩溃等异常场景）
     * 超过配置阈值未完成的 RUNNING 文档重置为 FAILED，允许用户手动重试
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void recoverStuckRunningDocuments() {
        long timeoutMinutes = scheduleProperties.getRunningTimeoutMinutes();
        DocumentStatusHelper.StuckRecoveryResult result = documentStatusHelper.recoverStuckRunning(timeoutMinutes);
        if (result.actualRecovered() > 0) {
            long effectiveTimeout = Math.max(timeoutMinutes, 10);
            log.warn("重置了 {} 个卡在 RUNNING 状态超过 {} 分钟的文档为 FAILED，候选 docIds={}",
                    result.actualRecovered(), effectiveTimeout, result.stuckDocIds());
        }
    }

    @Scheduled(fixedDelayString = "${rag.knowledge.schedule.scan-delay-ms:10000}")
    public void scan() {
        Date now = new Date();
        List<KnowledgeDocumentScheduleDO> schedules = scheduleMapper.selectList(
                new LambdaQueryWrapper<KnowledgeDocumentScheduleDO>()
                        .eq(KnowledgeDocumentScheduleDO::getEnabled, 1)
                        .and(wrapper -> wrapper.isNull(KnowledgeDocumentScheduleDO::getNextRunTime)
                                .or()
                                .le(KnowledgeDocumentScheduleDO::getNextRunTime, now))
                        .and(wrapper -> wrapper.isNull(KnowledgeDocumentScheduleDO::getLockUntil)
                                .or()
                                .lt(KnowledgeDocumentScheduleDO::getLockUntil, now))
                        .orderByAsc(KnowledgeDocumentScheduleDO::getNextRunTime)
                        .last("LIMIT " + Math.max(scheduleProperties.getBatchSize(), 1))
        );

        if (schedules == null || schedules.isEmpty()) {
            return;
        }

        for (KnowledgeDocumentScheduleDO schedule : schedules) {
            if (schedule == null || schedule.getId() == null) {
                continue;
            }
            ScheduleLockLease lease = lockManager.tryAcquire(schedule.getId(), now);
            if (lease == null) {
                continue;
            }
            try {
                knowledgeChunkExecutor.execute(() -> scheduleRefreshProcessor.process(lease));
            } catch (RejectedExecutionException e) {
                log.error("定时任务提交失败: scheduleId={}, docId={}, kbId={}",
                        schedule.getId(), schedule.getDocId(), schedule.getKbId(), e);
                lockManager.release(lease);
            }
        }
    }
}
```

### 4.18 `knowledge/service/KnowledgeDocumentScheduleService.java`（新建）

```java
package org.example.testrag.knowledge.service;

import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;

/**
 * 知识库文档定时任务服务
 */
public interface KnowledgeDocumentScheduleService {

    /**
     * 根据文档信息创建或更新定时任务记录
     *
     * @param documentDO 文档实体
     */
    void upsertSchedule(KnowledgeDocumentDO documentDO);

    /**
     * 当文档启用/禁用时同步定时任务（仅更新已存在的任务）
     *
     * @param documentDO 文档实体
     */
    void syncScheduleIfExists(KnowledgeDocumentDO documentDO);

    /**
     * 删除文档关联的定时任务及执行记录
     *
     * @param docId 文档ID
     */
    void deleteByDocId(String docId);
}
```

### 4.19 `knowledge/service/impl/KnowledgeDocumentScheduleServiceImpl.java`（新建）

```java
package org.example.testrag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.knowledge.config.KnowledgeScheduleProperties;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentScheduleExecDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentScheduleExecMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentScheduleMapper;
import org.example.testrag.knowledge.enums.SourceType;
import org.example.testrag.knowledge.schedule.CronScheduleHelper;
import org.example.testrag.knowledge.service.KnowledgeDocumentScheduleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Date;

/**
 * 定时任务记录读写：只对 sourceType=URL 的文档生效
 * <p>
 * upsert 与 syncIfExists 的区别只在"不存在时是否创建"：
 * 手动开始分块/编辑调度字段走 upsert（允许首次落记录），
 * 启用/禁用切换走 syncIfExists（不新建，避免给从未开启调度的文档凭空建行）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeDocumentScheduleServiceImpl implements KnowledgeDocumentScheduleService {

    private final KnowledgeDocumentScheduleMapper scheduleMapper;
    private final KnowledgeDocumentScheduleExecMapper scheduleExecMapper;
    private final KnowledgeScheduleProperties scheduleProperties;

    @Override
    public void upsertSchedule(KnowledgeDocumentDO documentDO) {
        syncSchedule(documentDO, true);
    }

    @Override
    public void syncScheduleIfExists(KnowledgeDocumentDO documentDO) {
        syncSchedule(documentDO, false);
    }

    private void syncSchedule(KnowledgeDocumentDO documentDO, boolean allowCreate) {
        if (documentDO == null) {
            return;
        }
        if (documentDO.getId() == null || documentDO.getKbId() == null) {
            return;
        }
        if (!SourceType.URL.getValue().equalsIgnoreCase(documentDO.getSourceType())) {
            return;
        }
        boolean docEnabled = documentDO.getEnabled() == null || documentDO.getEnabled() == 1;
        String cron = documentDO.getScheduleCron();
        boolean enabled = documentDO.getScheduleEnabled() != null && documentDO.getScheduleEnabled() == 1;
        if (!StringUtils.hasText(cron)) {
            enabled = false;
        }
        if (!docEnabled) {
            enabled = false;
        }

        Date nextRunTime = null;
        if (enabled) {
            try {
                if (CronScheduleHelper.isIntervalLessThan(cron, new Date(), scheduleProperties.getMinIntervalSeconds())) {
                    throw new ClientException("定时周期不能小于 " + scheduleProperties.getMinIntervalSeconds() + " 秒");
                }
                nextRunTime = CronScheduleHelper.nextRunTime(cron, new Date());
            } catch (IllegalArgumentException e) {
                throw new ClientException("定时表达式不合法");
            }
        }

        KnowledgeDocumentScheduleDO existing = scheduleMapper.selectOne(
                new LambdaQueryWrapper<KnowledgeDocumentScheduleDO>()
                        .eq(KnowledgeDocumentScheduleDO::getDocId, documentDO.getId())
                        .last("LIMIT 1")
        );

        if (existing == null) {
            if (!allowCreate) {
                return;
            }
            KnowledgeDocumentScheduleDO schedule = KnowledgeDocumentScheduleDO.builder()
                    .docId(documentDO.getId())
                    .kbId(documentDO.getKbId())
                    .cronExpr(cron)
                    .enabled(enabled ? 1 : 0)
                    .nextRunTime(nextRunTime)
                    .build();
            scheduleMapper.insert(schedule);
        } else {
            scheduleMapper.update(
                    new LambdaUpdateWrapper<KnowledgeDocumentScheduleDO>()
                            .eq(KnowledgeDocumentScheduleDO::getId, existing.getId())
                            .set(KnowledgeDocumentScheduleDO::getCronExpr, cron)
                            .set(KnowledgeDocumentScheduleDO::getEnabled, enabled ? 1 : 0)
                            .set(KnowledgeDocumentScheduleDO::getNextRunTime, nextRunTime)
            );
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByDocId(String docId) {
        if (!StringUtils.hasText(docId)) {
            return;
        }
        scheduleExecMapper.delete(new LambdaQueryWrapper<KnowledgeDocumentScheduleExecDO>()
                .eq(KnowledgeDocumentScheduleExecDO::getDocId, docId));
        scheduleMapper.delete(new LambdaQueryWrapper<KnowledgeDocumentScheduleDO>()
                .eq(KnowledgeDocumentScheduleDO::getDocId, docId));
    }
}
```

### 4.20 `config/ThreadPoolExecutorConfig.java`（新建）

```java
package org.example.testrag.config;

import cn.hutool.core.thread.ThreadFactoryBuilder;
import com.alibaba.ttl.threadpool.TtlExecutors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 线程池执行器配置类
 * 为系统中不同的业务场景配置独立的线程池，提高并发处理能力
 */
@Configuration
public class ThreadPoolExecutorConfig {

    /**
     * CPU核心数，用于动态计算线程池大小
     */
    public static final int CPU_COUNT = Runtime.getRuntime().availableProcessors();

    /**
     * 知识库文档分块线程池
     */
    @Bean
    public Executor knowledgeChunkExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                Math.max(2, CPU_COUNT >> 1),
                Math.max(4, CPU_COUNT),
                60,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(200),
                ThreadFactoryBuilder.create()
                        .setNamePrefix("kb_chunk_executor_")
                        .build(),
                new ThreadPoolExecutor.AbortPolicy()
        );
        return TtlExecutors.getTtlExecutor(executor);
    }
}
```

### 4.21 `TestragApplication.java`（编辑）

新增 import `org.springframework.scheduling.annotation.EnableScheduling;`，类注解改为：

```java
@SpringBootApplication
@EnableScheduling
public class TestragApplication {
```

### 4.22 `KnowledgeDocumentUpdateRequest.java`（编辑：+3 字段）

在 `ingestionSpec` 字段后追加：

```java
    /** 来源地址（仅 URL 类型文档可编辑） */
    private String sourceLocation;

    /** 是否启用定时拉取：1 启用 / 0 停用（仅 URL 类型文档可编辑） */
    private Integer scheduleEnabled;

    /** 定时拉取 Cron 表达式（仅 URL 类型文档可编辑） */
    private String scheduleCron;
```

### 4.23 `KnowledgeDocumentServiceImpl.java`（编辑：接线，共 7 处）

**① 新增 import**

```java
import org.example.testrag.knowledge.config.KnowledgeScheduleProperties;
import org.example.testrag.knowledge.handler.RemoteFileFetcher;
import org.example.testrag.knowledge.schedule.CronScheduleHelper;
import org.example.testrag.knowledge.service.KnowledgeDocumentScheduleService;
```

**② 新增 3 个依赖字段**（追加到现有 `private final` 字段块末尾）

```java
    private final KnowledgeDocumentScheduleService scheduleService;
    private final KnowledgeScheduleProperties scheduleProperties;
    private final RemoteFileFetcher remoteFileFetcher;
```

**③ `startChunk` 本地事务内**：将 `// TODO [阶段6.6] scheduleService.upsertSchedule(documentDO) —— 调度模块就绪后补` 整行替换为：

```java
                    scheduleService.upsertSchedule(documentDO);
```

**④ `validateSourceAndSchedule` 方法整体替换为**（落实 cron 校验，逻辑与蓝本一致）：

```java
    /** 来源+调度校验：URL 必填 sourceLocation；启用调度时校验 cron 合法性与最小间隔 */
    private void validateSourceAndSchedule(SourceType sourceType, KnowledgeDocumentUploadRequest request) {
        String sourceLocation = trimToNull(request.getSourceLocation());
        if (SourceType.URL == sourceType && !StringUtils.hasText(sourceLocation)) {
            throw new ClientException("来源地址不能为空");
        }
        if (!isScheduleEnabled(sourceType, request)) {
            return;
        }
        String scheduleCron = trimToNull(request.getScheduleCron());
        if (!StringUtils.hasText(scheduleCron)) {
            throw new ClientException("定时表达式不能为空");
        }
        try {
            if (CronScheduleHelper.isIntervalLessThan(scheduleCron, new Date(), scheduleProperties.getMinIntervalSeconds())) {
                throw new ClientException("定时周期不能小于 " + scheduleProperties.getMinIntervalSeconds() + " 秒");
            }
        } catch (IllegalArgumentException e) {
            throw new ClientException("定时表达式不合法");
        }
    }
```

**⑤ `resolveStoredFile` 方法**：URL 分支的 `throw new ClientException("URL 上传暂未实现，远程拉取模块未就绪");` 替换为：

```java
        return remoteFileFetcher.fetchAndStore(collectionName, sourceLocation);
```

（注意 testrag 现有签名形参名是 `collectionName`。）

**⑥ `delete` 方法内**：将 `// TODO [阶段6.6] scheduleService.deleteByDocId(docId) —— 调度模块就绪后补` 整行替换为：

```java
        scheduleService.deleteByDocId(docId);
```

**⑦ `update` 方法**：在 `processMode` 分支之后、`documentMapper.update(null, updateWrapper);` 之前插入调度字段分支，并在 update 调用后追加同步。方法尾部整体调整为：

```java
        // 处理定时调度相关字段（仅 URL 类型文档支持）
        boolean scheduleChanged = false;
        if (SourceType.URL.getValue().equalsIgnoreCase(documentDO.getSourceType())) {
            String newSourceLocation = requestParam.getSourceLocation();
            Integer newScheduleEnabled = requestParam.getScheduleEnabled();
            String newScheduleCron = requestParam.getScheduleCron();

            if (StringUtils.hasText(newSourceLocation)) {
                updateWrapper.set(KnowledgeDocumentDO::getSourceLocation, newSourceLocation.trim());
                scheduleChanged = true;
            }
            if (newScheduleEnabled != null) {
                updateWrapper.set(KnowledgeDocumentDO::getScheduleEnabled, newScheduleEnabled);
                scheduleChanged = true;
            }
            if (StringUtils.hasText(newScheduleCron)) {
                try {
                    CronScheduleHelper.nextRunTime(newScheduleCron, new Date());
                    // 验证 cron 周期不能太短（与 upsertSchedule 保持一致）
                    if (CronScheduleHelper.isIntervalLessThan(newScheduleCron, new Date(), scheduleProperties.getMinIntervalSeconds())) {
                        throw new ClientException("定时周期不能小于 " + scheduleProperties.getMinIntervalSeconds() + " 秒");
                    }
                } catch (IllegalArgumentException e) {
                    throw new ClientException("定时表达式不合法: " + e.getMessage());
                }
                updateWrapper.set(KnowledgeDocumentDO::getScheduleCron, newScheduleCron.trim());
                scheduleChanged = true;
            }

            // 验证：启用定时拉取时必须有 cron 和 sourceLocation
            if (scheduleChanged) {
                KnowledgeDocumentDO willBe = documentMapper.selectById(docId);
                Integer finalEnabled = newScheduleEnabled != null ? newScheduleEnabled : willBe.getScheduleEnabled();
                String finalCron = StringUtils.hasText(newScheduleCron) ? newScheduleCron.trim() : willBe.getScheduleCron();
                String finalLocation = StringUtils.hasText(newSourceLocation) ? newSourceLocation.trim() : willBe.getSourceLocation();

                if (finalEnabled != null && finalEnabled == 1) {
                    if (!StringUtils.hasText(finalCron)) {
                        throw new ClientException("启用定时拉取时必须设置定时表达式");
                    }
                    if (!StringUtils.hasText(finalLocation)) {
                        throw new ClientException("启用定时拉取时必须设置来源地址");
                    }
                }
            }
        }

        documentMapper.update(null, updateWrapper);

        if (scheduleChanged) {
            KnowledgeDocumentDO updated = documentMapper.selectById(docId);
            scheduleService.upsertSchedule(updated);
        }
    }
```

**⑧ 新增公有方法 `chunkDocument`**（供 `ScheduleRefreshProcessor` 调用，紧跟 `executeChunk` 之后）：

```java
    /**
     * 以给定文档实体执行一次分块任务（供定时调度链路同步调用）
     * <p>调度侧已完成运行权争抢与文件元数据预填，这里直接复用 runChunkTask 状态机
     */
    public void chunkDocument(KnowledgeDocumentDO documentDO) {
        if (documentDO == null) {
            return;
        }
        runChunkTask(documentDO);
    }
```

> 注意：`chunkDocument` **不加进** `KnowledgeDocumentService` 接口（与蓝本一致，调度处理器注入 Impl 具体类）。

---

## §5 配置与依赖

- **无需新增 yaml 配置**：`KnowledgeScheduleProperties` 全部字段带默认值（scanDelayMs=10000、lockSeconds=900、batchSize=20、minIntervalSeconds=60、runningTimeoutMinutes=30）；如需调整，在 `application.yml` 追加：

```yaml
rag:
  knowledge:
    schedule:
      scan-delay-ms: 10000
      lock-seconds: 900
      batch-size: 20
      min-interval-seconds: 60
      running-timeout-minutes: 30
```

- `@Scheduled` 的 `fixedDelayString = "${rag.knowledge.schedule.scan-delay-ms:10000}"` 引用的是 kebab-case 属性键，与 `rag.knowledge.schedule.scan-delay-ms` 对应（ relaxed binding 同时兼容 camelCase）。
- 依赖均已就绪：okhttp、ttl、hutool 都在 pom；`syncHttpClient` bean 已在 `HttpClientConfig` 注册。

---

## §6 验收步骤

1. **DDL**：执行 §4.1 两张表，`\d t_knowledge_document_schedule` 确认 `uk_doc_id` 唯一约束存在。
2. **编译**：`cd E:\IdeaProjects\testrag\backend; .\mvnw.cmd -DskipTests compile` → BUILD SUCCESS。
3. **启动自检**：应用能起来，无 bean 注入失败（重点：`knowledgeChunkExecutor` 按名注入、`KnowledgeScheduleProperties` 绑定）；日志可见 `@Scheduled` 任务注册。
4. **URL 上传落地**：`POST /knowledge-base/{kbId}/docs`，`sourceType=url`、`sourceLocation=<可访问的 .md URL>`、`scheduleEnabled=true`、`scheduleCron=0 */5 * * * *` → 上传成功，文档 `sourceType=url`，文件已入对象存储；`t_knowledge_document_schedule` 此时**仍无记录**（首次创建发生在 startChunk）。
5. **cron 校验**：同上但 `scheduleCron=* * * * * *`（每秒）→ 报「定时周期不能小于 60 秒」；`scheduleCron=bad` → 报「定时表达式不合法」。
6. **startChunk 建调度**：对该文档 `POST /knowledge-base/docs/{docId}/chunk` → `t_knowledge_document_schedule` 出现一行，`enabled=1`、`next_run_time` 为未来时间。
7. **到期刷新**：等 cron 到期（或手动把 `next_run_time` 改为过去时间）→ 10 秒内扫描拾取，`t_knowledge_document_schedule_exec` 新增记录：远程文件未变化时 `status=skipped`/`message=远程文件未变化`；改动远程文件后再到期 → `status=success`，文档 `file_url` 指向新文件、`chunk_count` 刷新，旧文件已从对象存储删除。
8. **并发互斥**：手动触发 `POST .../chunk` 使文档进入 RUNNING，同时把 `next_run_time` 改为过去 → 调度侧 exec 记 `skipped`（文档正在分块中），不重复分块。
9. **删除级联**：删除该文档 → `t_knowledge_document_schedule` 与 `t_knowledge_document_schedule_exec` 中该 docId 记录均被物理删除。
10. **update 调度编辑**：`PUT /knowledge-base/docs/{docId}` 传 `scheduleCron=0 0 * * * *` → 主表 `cron_expr` 与 `next_run_time` 同步更新；传 `scheduleEnabled=0` → 主表 `enabled=0`、`next_run_time=null`。
11. **卡死恢复**：手动把某文档置 `status=running` 且 `update_time` 改为 40 分钟前 → 1 分钟内被重置为 `failed`（日志有「重置了 N 个卡在 RUNNING 状态」）。

---

## §7 完成边界与后续

**本阶段完成即**：
- 两张调度表 + 全量调度组件（锁/心跳/状态写回/扫描/执行/恢复）落地；
- URL 上传经 `RemoteFileFetcher` 真实落地（替换「URL 上传暂未实现」桩）；
- 6.4 留下的 3 处 `TODO [阶段6.6]` 全部接线；
- update 支持调度字段编辑并与主表同步。

**本阶段明确不含（留待后续）**：
- **功能12 文档启用/禁用**：`enable(docId, enabled)` 内将调用 `scheduleService.syncScheduleIfExists(documentDO)`（本阶段已交付该方法）。
- **调度执行记录查询端点**：`t_knowledge_document_schedule_exec` 的列表/详情 API 与 VO（如前端需要，另行安排）。
- **`toVO.chunksEdited` 回填**：依赖页面3 的 `findEditedDocIds`，另行补齐。
- **Pipeline 数据通道**：`IngestionPipelineService`/`IngestionEngine` 仍不在范围。
