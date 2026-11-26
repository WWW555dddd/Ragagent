# testrag 页面 1（知识库列表）一比一复刻 — 实施提示词

> **用途**：把本文件交给一个已打开 `E:\IdeaProjects\testrag` 工作区的编码会话（或人工），按其内容把 ragent 的「页面 1：知识库 CRUD」功能一比一复刻到 testrag 后端。
> **来源**：`e:\IdeaProjects\ragent`（参考实现，页面 1 共 5 个接口）。
> **目标**：`E:\IdeaProjects\testrag\backend`（单模块 Spring Boot 3.5.7，包根 `org.example.testrag`）。
> **约定**：第 5 节为公共层改动条目（1 个新增异常类 + 3 处存量文件修改），其余各节全部为**新增文件**，每个文件给出完整内容，原样写入即可；Java 代码中的注释、错误消息文案与 ragent 保持一字不差。

---

## 0. 给实施会话的指令（直接照做）

1. 打开 testrag 项目，确认可编辑 `backend\src\main\java\org\example\testrag` 与 `backend\src\main\resources\db`。
2. 按第 4 ~ 10 节给出的路径与完整内容，逐个创建/修改文件（文件顺序建议：SQL → 现有文件改动 → 公共 MQ 基建 → rag 占位基建 → knowledge DAO → Controller/Service → MQ 清理链路）。
3. 全部完成后执行第 11 节验证步骤（编译 + 冒烟），验收标准见第 13 节。
4. 严禁自行"优化"：字段名（如 `createdBy/updatedBy` 而非 testrag 既有 DO 的 `createBy/updateBy`）、接口路径、错误文案、类名均与 ragent 对齐；这是复刻任务的目标。

---

## 1. 任务背景与已确认决策

在 testrag 中实现 ragent「页面 1：KnowledgeListPage — 知识库 CRUD（/knowledge-base）」的以下 5 个功能，一比一复刻：

| # | 功能 | 接口 | 关键行为 |
|---|------|------|----------|
| 1 | 分页查询 | `GET /knowledge-base` | 名称模糊匹配、按 updateTime 倒序、聚合 documentCount |
| 2 | 查询详情 | `GET /knowledge-base/{kb-id}` | 不存在抛 ClientException |
| 3 | 创建知识库 | `POST /knowledge-base` | 名称/Collection 双重重复校验（ServiceException）、建存储目录、确保向量空间 |
| 4 | 重命名 | `PUT /knowledge-base/{kb-id}` | 名称非空 + 重复校验（排除自身）、空名报错 |
| 5 | 删除知识库 | `DELETE /knowledge-base/{kb-id}` | 有文档禁止删除；**事务消息**：本地事务软删 + 提交后 MQ 异步级联清理 |

**已与用户确认的三项决策**：
1. **轻量占位复刻**：新增 `VectorStoreAdmin` / `FileStorageService` 接口 + 日志占位实现，保留 ragent 完整调用链与「事务提交后才清理」语义（真实实现后续阶段替换）。
2. **文档表一并创建**：建 `t_knowledge_document` 表 + `KnowledgeDocumentDO` + Mapper（pageQuery 的 documentCount 与 delete 的文档保护依赖它，也为页面 2 打底）。
3. **仅后端**：不实现前端页面；不改动 testrag 现有任何业务代码（只做第 5 节的 4 处最小改动）。

---

## 2. 目标项目（testrag）约定 — 实施前必读

- 包根 `org.example.testrag`；每个模块按 `controller / service / dao / mq` 分层（本次新增 `knowledge`、`rag`、`common.mq` 三个包）。
- 统一响应 `org.example.testrag.common.convention.result.Result/Results`（`"0"`=成功）；异常 `ClientException`（code `A000001`）；**本次新增** `ServiceException`（code `B000001`）。
- 用户上下文 `org.example.testrag.common.context.UserContext`（`getUsername()` 取登录名；Sa-Token 拦截器保证 /knowledge-base/** 均已登录）。
- MyBatis-Plus 3.5.14：Mapper 必须加 `@Mapper`（项目未用 @MapperScan）；逻辑删除字段 `deleted` + `@TableLogic`；主键 `@TableId(type = IdType.ASSIGN_ID)`；`createTime/updateTime` 由 `MybatisPlusMetaObjectHandler` 按 `@TableField(fill=...)` 自动填充。
- **审计字段命名对齐 ragent**：知识库/文档 DO 使用 `createdBy/updatedBy`（由 Service 手动从 `UserContext.getUsername()` 赋值，与 ragent 完全一致）；不要改成 testrag 其他 DO 的 `createBy/updateBy`。
- 文件不带 license header；注释用中文；RocketMQ 2.3.5 starter 已在 pom 中启用（name-server `127.0.0.1:9876`，producer group `testrag-producer_pg` 已配置）。
- SQL 脚本放 `backend\src\main\resources\db\`，风格：`CREATE TABLE IF NOT EXISTS` + 中文头注释。

---

## 3. 改动总览（共 33 个文件：30 新增 + 3 处修改）

| 类别 | 文件 | 动作 |
|------|------|------|
| SQL | `resources\db\t_knowledge_base.sql`、`t_knowledge_document.sql` | 新增 |
| 现有文件 | `common\convention\exception\ServiceException.java` | 新增 |
| 现有文件 | `common\convention\result\Results.java` | 改动（加无参 success） |
| 现有文件 | `common\convention\exception\GlobalExceptionHandler.java` | 改动（加 ServiceException 处理） |
| 现有文件 | `pom.xml` | 改动（postgresql scope） |
| 公共 MQ | `common\mq\MessageWrapper.java` + `common\mq\producer\{MessageQueueProducer, TransactionChecker, DelegatingTransactionListener, RocketMQProducerAdapter}.java` | 新增 |
| 公共 MQ | `config\RocketMQAutoConfiguration.java` | 新增 |
| rag 基建 | `rag\core\vector\{VectorSpaceId, VectorSpaceSpec, VectorStoreAdmin, LoggingVectorStoreAdmin}.java` | 新增 |
| rag 基建 | `rag\service\FileStorageService.java`、`rag\service\impl\LoggingFileStorageService.java` | 新增 |
| knowledge | `knowledge\dao\handler\JsonbTypeHandler.java` | 新增 |
| knowledge | `knowledge\dao\entity\{KnowledgeBaseDO, KnowledgeDocumentDO}.java` | 新增 |
| knowledge | `knowledge\dao\mapper\{KnowledgeBaseMapper, KnowledgeDocumentMapper}.java` | 新增 |
| knowledge | `knowledge\controller\request\{KnowledgeBaseCreateRequest, KnowledgeBaseUpdateRequest, KnowledgeBasePageRequest}.java` | 新增 |
| knowledge | `knowledge\controller\vo\KnowledgeBaseVO.java` | 新增 |
| knowledge | `knowledge\controller\KnowledgeBaseController.java` | 新增 |
| knowledge | `knowledge\service\KnowledgeBaseService.java`、`knowledge\service\impl\KnowledgeBaseServiceImpl.java` | 新增 |
| knowledge | `knowledge\mq\event\KnowledgeBaseCleanupEvent.java` | 新增 |
| knowledge | `knowledge\mq\KnowledgeBaseCleanupConsumer.java`、`KnowledgeBaseCleanupTransactionChecker.java` | 新增 |

> Java 文件路径前缀均为 `E:\IdeaProjects\testrag\backend\src\main\java\org\example\testrag\`。

---

## 4. SQL 脚本（新增，2 个文件）

### 4.1 `backend\src\main\resources\db\t_knowledge_base.sql`

```sql
-- 知识库表（t_knowledge_base）
-- collection_name: 向量库 Collection 名称（创建后禁止修改），全局唯一
-- deleted: 逻辑删除标记（配合 MyBatis-Plus @TableLogic）
CREATE TABLE IF NOT EXISTS t_knowledge_base (
    id              VARCHAR(20)  NOT NULL PRIMARY KEY,
    name            VARCHAR(128) NOT NULL,
    embedding_model VARCHAR(64)  NOT NULL,
    collection_name VARCHAR(64)  NOT NULL,
    created_by      VARCHAR(20)  NOT NULL,
    updated_by      VARCHAR(20),
    create_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         SMALLINT     NOT NULL DEFAULT 0,
    CONSTRAINT uk_collection_name UNIQUE (collection_name)
);
CREATE INDEX IF NOT EXISTS idx_kb_name ON t_knowledge_base (name);
COMMENT ON TABLE t_knowledge_base IS '知识库表';
```

### 4.2 `backend\src\main\resources\db\t_knowledge_document.sql`

```sql
-- 知识库文档表（t_knowledge_document）
-- 页面 1（知识库列表）仅用于 documentCount 聚合与删除前文档保护校验，完整文档管理随页面 2 接入
-- ingestion_spec: 文档级摄取配置（JSON），配合 JsonbTypeHandler 读写
-- deleted: 逻辑删除标记（配合 MyBatis-Plus @TableLogic）
CREATE TABLE IF NOT EXISTS t_knowledge_document (
    id               VARCHAR(20)   NOT NULL PRIMARY KEY,
    kb_id            VARCHAR(20)   NOT NULL,
    doc_name         VARCHAR(256)  NOT NULL,
    enabled          SMALLINT      NOT NULL DEFAULT 1,
    chunk_count      INTEGER       DEFAULT 0,
    file_url         VARCHAR(1024) NOT NULL,
    file_type        VARCHAR(16)   NOT NULL,
    mime_type        VARCHAR(128),
    file_size        BIGINT,
    process_mode     VARCHAR(16)   DEFAULT 'chunk',
    status           VARCHAR(16)   NOT NULL DEFAULT 'pending',
    source_type      VARCHAR(16),
    source_location  VARCHAR(1024),
    schedule_enabled SMALLINT,
    schedule_cron    VARCHAR(64),
    ingestion_spec   JSONB,
    pipeline_id      VARCHAR(20),
    created_by       VARCHAR(20)   NOT NULL,
    updated_by       VARCHAR(20),
    create_time      TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted          SMALLINT      NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_kb_id ON t_knowledge_document (kb_id);
COMMENT ON TABLE t_knowledge_document IS '知识库文档表';
```

---

## 5. 公共层改动（4 个条目：1 新增 + 3 修改）

### 5.1 【新增】`common\convention\exception\ServiceException.java`

```java
package org.example.testrag.common.convention.exception;

import lombok.Getter;

/**
 * 服务端异常：服务内部执行失败、资源冲突等由服务侧导致的问题
 */
@Getter
public class ServiceException extends RuntimeException {

    private final String code;

    public ServiceException(String message) {
        super(message);
        this.code = "B000001";
    }

    public ServiceException(String code, String message) {
        super(message);
        this.code = code;
    }
}
```

### 5.2 【修改】`common\convention\result\Results.java`

找到：

```java
    public static <T> Result<T> success(T data) {
```

替换为：

```java
    public static <T> Result<T> success() {
        return success(null);
    }

    public static <T> Result<T> success(T data) {
```

> 说明：ragent 的 Controller 使用无参 `Results.success()` 返回 `Result<Void>`，此重载用于保持 Controller 代码一比一。

### 5.3 【修改】`common\convention\exception\GlobalExceptionHandler.java`

找到：

```java
    /** Sa-Token 未登录异常 */
```

替换为：

```java
    /** 服务端异常 */
    @ExceptionHandler(ServiceException.class)
    public Result<?> handleServiceException(ServiceException e) {
        log.warn("服务端异常: code={}, message={}", e.getCode(), e.getMessage());
        return Results.failure(e.getCode(), e.getMessage());
    }

    /** Sa-Token 未登录异常 */
```

> 说明：`ServiceException` 与 `GlobalExceptionHandler` 同包，无需新增 import。

### 5.4 【修改】`backend\pom.xml`

找到：

```xml
        <dependency>
            <groupId>org.postgresql</groupId>
            <artifactId>postgresql</artifactId>
            <scope>runtime</scope>
        </dependency>
```

替换为：

```xml
        <!-- PG 驱动：JsonbTypeHandler 编译期需要 org.postgresql.util.PGobject，故为 compile scope -->
        <dependency>
            <groupId>org.postgresql</groupId>
            <artifactId>postgresql</artifactId>
        </dependency>
```

> 说明：`JsonbTypeHandler`（第 8.1 节）编译期依赖 `org.postgresql.util.PGobject`，`runtime` scope 不在编译类路径上，必须放开。

---

## 6. 公共 MQ 基建（新增，6 个文件）

> ragent 的通用 MQ 能力位于 framework 模块；testrag 无 framework 模块，平移至 `common.mq` 包，代码逻辑保持一致。

### 6.1 `common\mq\MessageWrapper.java`

```java
package org.example.testrag.common.mq;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.UUID;

/**
 * 消息体包装器
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MessageWrapper<T> implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 业务 key
     */
    private String keys;

    /**
     * 业务载荷
     */
    private T body;

    /**
     * 唯一标识，用于客户端幂等验证
     */
    @Builder.Default
    private String uuid = UUID.randomUUID().toString();

    /**
     * 消息发送时间
     */
    @Builder.Default
    private Long timestamp = System.currentTimeMillis();
}
```

### 6.2 `common\mq\producer\MessageQueueProducer.java`

```java
package org.example.testrag.common.mq.producer;

import org.apache.rocketmq.client.producer.SendResult;

import java.util.function.Consumer;

/**
 * 消息队列生产者接口
 */
public interface MessageQueueProducer {

    /**
     * 发送消息
     *
     * @param topic   目标 topic
     * @param keys    业务 key，可用于幂等判断
     * @param bizDesc 业务描述，用于日志标识
     * @param body    业务载荷
     * @return RocketMQ 发送结果，包含 msgId、sendStatus 等信息
     */
    SendResult send(String topic, String keys, String bizDesc, Object body);

    /**
     * 发送事务消息
     * <p>
     * 流程：发送 half 消息 → 执行本地事务 → 根据结果 commit/rollback
     * <p>
     * 事务回查由按 topic 注册的 {@link TransactionChecker} 处理，需提前通过
     * {@link DelegatingTransactionListener#registerChecker(String, TransactionChecker)} 注册
     *
     * @param topic            目标 topic
     * @param keys             业务 key
     * @param bizDesc          业务描述
     * @param body             业务载荷
     * @param localTransaction 本地事务逻辑，在 half 消息发送成功后执行；抛异常则回滚消息
     */
    void sendInTransaction(String topic, String keys, String bizDesc, Object body,
                           Consumer<Object> localTransaction);
}
```

### 6.3 `common\mq\producer\TransactionChecker.java`

```java
package org.example.testrag.common.mq.producer;

import org.example.testrag.common.mq.MessageWrapper;

/**
 * 事务消息回查接口，按 topic 注册到 {@link DelegatingTransactionListener}
 * <p>
 * 回查时 Broker 可能将请求发送到任意实例，因此实现类必须基于消息内容（而非内存状态）查询 DB 判断本地事务是否已提交。
 */
public interface TransactionChecker {

    /**
     * 检查本地事务是否已提交
     *
     * @param message 消息体，包含业务载荷，可从中提取业务参数查询 DB
     * @return true 表示本地事务已提交（消息可投递），false 表示已回滚（消息丢弃）
     */
    boolean check(MessageWrapper<?> message);
}
```

### 6.4 `common\mq\producer\DelegatingTransactionListener.java`

```java
package org.example.testrag.common.mq.producer;

import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.example.testrag.common.mq.MessageWrapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.Message;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

/**
 * 通用的 RocketMQ 事务消息监听器
 */
@Slf4j
@RocketMQTransactionListener
public class DelegatingTransactionListener implements RocketMQLocalTransactionListener {

    static final String HEADER_TX_ID = "TRANSACTION_CONTEXT_ID";
    static final String HEADER_TOPIC = "TRANSACTION_TOPIC";

    /**
     * 本地事务执行逻辑，per-message，仅当前实例有效
     */
    private final ConcurrentMap<String, Consumer<Object>> localTransactionMap = new ConcurrentHashMap<>();

    /**
     * 事务回查逻辑，per-topic，所有实例共享（Spring Bean 注册）
     */
    private final ConcurrentMap<String, TransactionChecker> checkerMap = new ConcurrentHashMap<>();

    @Autowired
    private PlatformTransactionManager transactionManager;

    public void registerLocalTransaction(String txId, Consumer<Object> localTransaction) {
        localTransactionMap.put(txId, localTransaction);
    }

    void unregisterLocalTransaction(String txId) {
        localTransactionMap.remove(txId);
    }

    public void registerChecker(String topic, TransactionChecker checker) {
        checkerMap.put(topic, checker);
    }

    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message message, Object arg) {
        String txId = (String) message.getHeaders().get(HEADER_TX_ID);
        Consumer<Object> localTransaction = txId != null ? localTransactionMap.remove(txId) : null;
        if (localTransaction == null) {
            log.error("[事务消息] 未找到本地事务逻辑, txId={}", txId);
            return RocketMQLocalTransactionState.ROLLBACK;
        }
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> localTransaction.accept(arg));
            return RocketMQLocalTransactionState.COMMIT;
        } catch (Exception e) {
            log.error("[事务消息] 本地事务执行失败, txId={}", txId, e);
            return RocketMQLocalTransactionState.ROLLBACK;
        }
    }

    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message message) {
        String topic = (String) message.getHeaders().get(HEADER_TOPIC);
        TransactionChecker checker = topic != null ? checkerMap.get(topic) : null;
        if (checker == null) {
            log.warn("[事务消息] 回查时未找到 topic={} 对应的 checker, 默认 ROLLBACK", topic);
            return RocketMQLocalTransactionState.ROLLBACK;
        }
        try {
            MessageWrapper<?> wrapper = (MessageWrapper<?>) message.getPayload();
            boolean committed = checker.check(wrapper);
            RocketMQLocalTransactionState state = committed
                    ? RocketMQLocalTransactionState.COMMIT
                    : RocketMQLocalTransactionState.ROLLBACK;
            log.info("[事务消息] 回查结果: topic={}, state={}", topic, state);
            return state;
        } catch (Exception e) {
            log.error("[事务消息] 回查异常, topic={}", topic, e);
            return RocketMQLocalTransactionState.UNKNOWN;
        }
    }
}
```

### 6.5 `common\mq\producer\RocketMQProducerAdapter.java`

```java
package org.example.testrag.common.mq.producer;

import cn.hutool.core.util.StrUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.common.message.MessageConst;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.example.testrag.common.mq.MessageWrapper;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * 基于 RocketMQ 的消息生产者
 */
@Slf4j
@RequiredArgsConstructor
public class RocketMQProducerAdapter implements MessageQueueProducer {

    private final RocketMQTemplate rocketMQTemplate;
    private final DelegatingTransactionListener transactionListener;

    @Override
    public SendResult send(String topic, String keys, String bizDesc, Object body) {
        keys = StrUtil.isEmpty(keys) ? UUID.randomUUID().toString() : keys;

        Message<MessageWrapper<Object>> message = MessageBuilder
                .withPayload(MessageWrapper.builder().keys(keys).body(body).build())
                .setHeader(MessageConst.PROPERTY_KEYS, keys)
                .build();

        SendResult sendResult;
        try {
            sendResult = rocketMQTemplate.syncSend(topic, message);
        } catch (Throwable ex) {
            log.error("[生产者] {} - 消息发送失败，topic: {}, keys: {}", bizDesc, topic, keys, ex);
            throw ex;
        }

        log.info("[生产者] {} - 发送结果: {}, 消息ID: {}, Keys: {}", bizDesc, sendResult.getSendStatus(), sendResult.getMsgId(), keys);
        return sendResult;
    }

    @Override
    public void sendInTransaction(String topic, String keys, String bizDesc, Object body,
                                  Consumer<Object> localTransaction) {
        keys = StrUtil.isEmpty(keys) ? UUID.randomUUID().toString() : keys;
        String txId = UUID.randomUUID().toString();

        transactionListener.registerLocalTransaction(txId, localTransaction);

        Message<MessageWrapper<Object>> message = MessageBuilder
                .withPayload(MessageWrapper.builder().keys(keys).body(body).build())
                .setHeader(MessageConst.PROPERTY_KEYS, keys)
                .setHeader(DelegatingTransactionListener.HEADER_TX_ID, txId)
                .setHeader(DelegatingTransactionListener.HEADER_TOPIC, topic)
                .build();

        TransactionSendResult sendResult;
        try {
            sendResult = rocketMQTemplate.sendMessageInTransaction(topic, message, null);
        } catch (Throwable ex) {
            transactionListener.unregisterLocalTransaction(txId);
            log.error("[生产者] {} - 事务消息发送失败，topic: {}, keys: {}", bizDesc, topic, keys, ex);
            throw ex;
        }
        if (sendResult.getSendStatus() != SendStatus.SEND_OK) {
            transactionListener.unregisterLocalTransaction(txId);
        }

        log.info("[生产者] {} - 事务消息发送结果: {}, 本地事务状态: {}, 消息ID: {}, Keys: {}",
                bizDesc, sendResult.getSendStatus(), sendResult.getLocalTransactionState(), sendResult.getMsgId(), keys);
    }
}
```

### 6.6 `config\RocketMQAutoConfiguration.java`

```java
package org.example.testrag.config;

import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.example.testrag.common.mq.producer.DelegatingTransactionListener;
import org.example.testrag.common.mq.producer.MessageQueueProducer;
import org.example.testrag.common.mq.producer.RocketMQProducerAdapter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RocketMQ 消息队列自动装配配置
 */
@Configuration
public class RocketMQAutoConfiguration {

    @Bean
    public DelegatingTransactionListener delegatingTransactionListener() {
        return new DelegatingTransactionListener();
    }

    @Bean
    public MessageQueueProducer messageQueueProducer(RocketMQTemplate rocketMQTemplate,
                                                     DelegatingTransactionListener transactionListener) {
        return new RocketMQProducerAdapter(rocketMQTemplate, transactionListener);
    }
}
```

---

## 7. rag 占位基建（新增，6 个文件）

> ragent 中 `VectorStoreAdmin` / `FileStorageService` 分别有 Milvus/PG 与 S3/OSS 的真实实现；testrag 阶段尚无对应依赖代码，按已确认决策先落**接口 + 日志占位实现**，保留完整调用链，后续阶段替换。`VectorStoreAdmin` / `VectorSpaceId` / `VectorSpaceSpec` 三个类型与 ragent 一比一。

### 7.1 `rag\core\vector\VectorSpaceId.java`

```java
package org.example.testrag.rag.core.vector;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VectorSpaceId {

    /**
     * 逻辑名称：对业务层暴露的名字，跨引擎保持一致
     * 例如：kb_employee_policy
     */
    String logicalName;

    /**
     * 可选：命名空间 / 数据库 / 索引前缀 等
     * 例如：milvus database / ES 索引前缀
     */
    String namespace;
}
```

### 7.2 `rag\core\vector\VectorSpaceSpec.java`

```java
package org.example.testrag.rag.core.vector;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VectorSpaceSpec {

    /**
     * 向量空间标识
     */
    private VectorSpaceId spaceId;

    /**
     * 备注
     */
    private String remark;
}
```

### 7.3 `rag\core\vector\VectorStoreAdmin.java`

```java
package org.example.testrag.rag.core.vector;

/**
 * 向量空间元数据/索引管理（与检索解耦）
 * 用于确保空间存在：不存在就按规格创建；存在则校验兼容性
 */
public interface VectorStoreAdmin {

    /**
     * 幂等：确保向量空间存在（不存在则创建）
     *
     * @param spec 向量空间规格（跨引擎统一定义）
     */
    void ensureVectorSpace(VectorSpaceSpec spec);

    /**
     * 只判断存在性（不创建）
     */
    boolean vectorSpaceExists(VectorSpaceId spaceId);

    /**
     * 幂等：销毁向量空间（与 {@link #ensureVectorSpace} 对应）
     * <p>
     * - Milvus：删除该知识库对应的 collection（不存在则跳过）
     * - PG：删除共享表中属于该 collection 的残留向量行（不动共享 HNSW 索引）
     *
     * @param collectionName 知识库 collection 名称
     */
    void dropVectorSpace(String collectionName);
}
```

### 7.4 `rag\core\vector\LoggingVectorStoreAdmin.java`（占位实现）

```java
package org.example.testrag.rag.core.vector;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * VectorStoreAdmin 占位实现：仅记录日志，不产生真实副作用
 * <p>
 * 待向量库阶段（pgvector / Milvus 接入）替换为真实实现
 */
@Slf4j
@Component
public class LoggingVectorStoreAdmin implements VectorStoreAdmin {

    @Override
    public void ensureVectorSpace(VectorSpaceSpec spec) {
        log.info("[向量库占位] ensureVectorSpace，spec={}", spec);
    }

    @Override
    public boolean vectorSpaceExists(VectorSpaceId spaceId) {
        return false;
    }

    @Override
    public void dropVectorSpace(String collectionName) {
        log.info("[向量库占位] dropVectorSpace，collectionName={}", collectionName);
    }
}
```

### 7.5 `rag\service\FileStorageService.java`（裁至页面 1 所需方法）

```java
package org.example.testrag.rag.service;

/**
 * 文件存储服务：后端无关的高层门面
 * <p>
 * 页面 1（知识库列表）仅使用知识库空间的创建/删除两个幂等操作；
 * 文档上传、流式读取、资产上传等完整能力随文档管理阶段（页面 2）补齐
 */
public interface FileStorageService {

    /**
     * 创建知识库空间（幂等）：在全局知识库桶下建立目录（写 {namespace}/ 标记对象）
     *
     * @param namespace 知识库命名空间（collectionName）
     */
    void createKnowledgeSpace(String namespace);

    /**
     * 删除知识库空间（幂等）：清空全局知识库桶下 {namespace}/ 前缀的所有对象
     * <p>
     * 只删该知识库目录，绝不删桶
     *
     * @param namespace 知识库命名空间（collectionName）
     */
    void deleteKnowledgeSpace(String namespace);
}
```

### 7.6 `rag\service\impl\LoggingFileStorageService.java`（占位实现）

```java
package org.example.testrag.rag.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.example.testrag.rag.service.FileStorageService;
import org.springframework.stereotype.Component;

/**
 * FileStorageService 占位实现：仅记录日志，不产生真实副作用
 * <p>
 * 待对象存储阶段（S3 / MinIO 接入，rag.storage 配置已就绪）替换为真实实现
 */
@Slf4j
@Component
public class LoggingFileStorageService implements FileStorageService {

    @Override
    public void createKnowledgeSpace(String namespace) {
        log.info("[对象存储占位] createKnowledgeSpace，namespace={}", namespace);
    }

    @Override
    public void deleteKnowledgeSpace(String namespace) {
        log.info("[对象存储占位] deleteKnowledgeSpace，namespace={}", namespace);
    }
}
```

---

## 8. knowledge DAO 层（新增，5 个文件）

### 8.1 `knowledge\dao\handler\JsonbTypeHandler.java`

```java
package org.example.testrag.knowledge.dao.handler;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.postgresql.util.PGobject;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

public class JsonbTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType) throws SQLException {
        PGobject jsonObject = new PGobject();
        jsonObject.setType("jsonb");
        jsonObject.setValue(parameter);
        ps.setObject(i, jsonObject);
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return rs.getString(columnName);
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return rs.getString(columnIndex);
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return cs.getString(columnIndex);
    }
}
```

### 8.2 `knowledge\dao\entity\KnowledgeBaseDO.java`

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
 * 知识库实体
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_knowledge_base")
public class KnowledgeBaseDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 知识库名称
     */
    private String name;

    /**
     * 嵌入模型标识，如：qwen3-embedding:8b-fp16
     */
    private String embeddingModel;

    /**
     * Milvus Collection 名称（创建后禁止修改）
     */
    private String collectionName;

    /**
     * 创建人
     */
    private String createdBy;

    /**
     * 修改人
     */
    private String updatedBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    /**
     * 是否删除：0-正常，1-删除
     */
    @TableLogic
    private Integer deleted;
}
```

### 8.3 `knowledge\dao\entity\KnowledgeDocumentDO.java`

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
import org.example.testrag.knowledge.dao.handler.JsonbTypeHandler;

import java.util.Date;

/**
 * 知识库文档实体
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_knowledge_document")
public class KnowledgeDocumentDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 所属知识库 ID
     */
    private String kbId;

    /**
     * 文档名称
     */
    private String docName;

    /**
     * 来源类型：file / url
     */
    private String sourceType;

    /**
     * 来源位置（URL）
     */
    private String sourceLocation;

    /**
     * 是否开启定时拉取：1-启用，0-禁用
     */
    private Integer scheduleEnabled;

    /**
     * 定时表达式（cron）
     */
    private String scheduleCron;

    /**
     * 是否启用：1-启用，0-禁用
     */
    private Integer enabled;

    /**
     * 分块数（chunk 数量）
     */
    private Integer chunkCount;

    /**
     * 文件地址（存 OSS / NFS 等路径）
     */
    private String fileUrl;

    /**
     * 文件类型：pdf / markdown / docx 等
     */
    private String fileType;

    /**
     * 真实 MIME 类型
     * <p>
     * 与展示用的 {@link #fileType} 是两个不同的事实：这个由字节探测得出、只服务解析路由；
     * 那个由扩展名得出、只服务图标与预览。把展示短标签当 MIME 用过，那是一整类串线缺陷的根源
     */
    private String mimeType;

    /**
     * 文件大小（单位字节）
     */
    private Long fileSize;

    /**
     * 处理模式：chunk / pipeline
     * - chunk: 使用分块策略直接分块
     * - pipeline: 使用数据通道进行清洗处理
     */
    private String processMode;

    /**
     * 文档级摄取配置（JSON）：解析档位 + 分块预算
     * 仅在 processMode=chunk 时有效
     * <p>
     * 取代原先的"分块策略列 + 自由 JSON 配置列"：策略枚举在真实链路上不产生任何差异，
     * 而自由 JSON 的键由前端手工拼、后端分三处用硬编码字符串探测
     */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private String ingestionSpec;

    /**
     * 数据通道（Pipeline）ID
     * 仅在 processMode=pipeline 时有效
     */
    private String pipelineId;

    /**
     * 状态：
     * - pending：待向量化
     * - running：向量化中
     * - failed：向量化失败
     * - success：向量化完成
     */
    private String status;

    /**
     * 创建人
     */
    private String createdBy;

    /**
     * 修改人
     */
    private String updatedBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    /**
     * 是否删除：0-正常，1-删除
     */
    @TableLogic
    private Integer deleted;
}
```

### 8.4 `knowledge\dao\mapper\KnowledgeBaseMapper.java`

```java
package org.example.testrag.knowledge.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;

@Mapper
public interface KnowledgeBaseMapper extends BaseMapper<KnowledgeBaseDO> {
}
```

### 8.5 `knowledge\dao\mapper\KnowledgeDocumentMapper.java`

```java
package org.example.testrag.knowledge.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;

@Mapper
public interface KnowledgeDocumentMapper extends BaseMapper<KnowledgeDocumentDO> {
}
```

---

## 9. knowledge 模块：请求/VO/Controller/Service（新增，7 个文件）

### 9.1 `knowledge\controller\request\KnowledgeBaseCreateRequest.java`

```java
package org.example.testrag.knowledge.controller.request;

import lombok.Data;

@Data
public class KnowledgeBaseCreateRequest {

    /**
     * 知识库名称
     */
    private String name;

    /**
     * 嵌入模型，如 qwen3-embedding:8b-fp16
     */
    private String embeddingModel;

    /**
     * Milvus Collection 名称
     */
    private String collectionName;
}
```

### 9.2 `knowledge\controller\request\KnowledgeBaseUpdateRequest.java`

```java
package org.example.testrag.knowledge.controller.request;

import lombok.Data;

@Data
public class KnowledgeBaseUpdateRequest {

    private String id;

    /**
     * 知识库名称（可修改）
     */
    private String name;

    /**
     * 嵌入模型（有文档分块后禁止修改）
     */
    private String embeddingModel;
}
```

### 9.3 `knowledge\controller\request\KnowledgeBasePageRequest.java`

```java
package org.example.testrag.knowledge.controller.request;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;

/**
 * 知识库分页查询请求
 */
@Data
public class KnowledgeBasePageRequest extends Page {

    /**
     * 知识库名称（支持模糊匹配）
     */
    private String name;
}
```

> 注意：与 ragent 一致，使用**裸类型**继承 `Page`（`current`/`size` 直接由 Spring 从查询参数绑定）。

### 9.4 `knowledge\controller\vo\KnowledgeBaseVO.java`

```java
package org.example.testrag.knowledge.controller.vo;

import lombok.Data;

import java.util.Date;

/**
 * 知识库前端返回对象
 */
@Data
public class KnowledgeBaseVO {

    /**
     * 知识库ID
     */
    private String id;

    /**
     * 知识库名称
     */
    private String name;

    /**
     * 嵌入模型标识
     */
    private String embeddingModel;

    /**
     * Milvus Collection 名称
     */
    private String collectionName;

    /**
     * 文档数量
     */
    private Long documentCount;

    /**
     * 创建人
     */
    private String createdBy;

    /**
     * 创建时间
     */
    private Date createTime;

    /**
     * 更新时间
     */
    private Date updateTime;
}
```

### 9.5 `knowledge\controller\KnowledgeBaseController.java`

```java
package org.example.testrag.knowledge.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.knowledge.controller.request.KnowledgeBaseCreateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeBasePageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeBaseUpdateRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeBaseVO;
import org.example.testrag.knowledge.service.KnowledgeBaseService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库控制器
 * 提供知识库的增删改查等基础操作接口
 */
@RestController
@RequiredArgsConstructor
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;

    /**
     * 创建知识库
     */
    @PostMapping("/knowledge-base")
    public Result<String> createKnowledgeBase(@RequestBody KnowledgeBaseCreateRequest requestParam) {
        return Results.success(knowledgeBaseService.create(requestParam));
    }

    /**
     * 重命名知识库
     */
    @PutMapping("/knowledge-base/{kb-id}")
    public Result<Void> renameKnowledgeBase(@PathVariable("kb-id") String kbId,
                                            @RequestBody KnowledgeBaseUpdateRequest requestParam) {
        knowledgeBaseService.rename(kbId, requestParam);
        return Results.success();
    }

    /**
     * 删除知识库
     */
    @DeleteMapping("/knowledge-base/{kb-id}")
    public Result<Void> deleteKnowledgeBase(@PathVariable("kb-id") String kbId) {
        knowledgeBaseService.delete(kbId);
        return Results.success();
    }

    /**
     * 查询知识库详情
     */
    @GetMapping("/knowledge-base/{kb-id}")
    public Result<KnowledgeBaseVO> queryKnowledgeBase(@PathVariable("kb-id") String kbId) {
        return Results.success(knowledgeBaseService.queryById(kbId));
    }

    /**
     * 分页查询知识库列表
     */
    @GetMapping("/knowledge-base")
    public Result<IPage<KnowledgeBaseVO>> pageQuery(KnowledgeBasePageRequest requestParam) {
        return Results.success(knowledgeBaseService.pageQuery(requestParam));
    }
}
```

### 9.6 `knowledge\service\KnowledgeBaseService.java`

```java
package org.example.testrag.knowledge.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.example.testrag.knowledge.controller.request.KnowledgeBaseCreateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeBasePageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeBaseUpdateRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeBaseVO;

/**
 * 知识库服务接口
 */
public interface KnowledgeBaseService {

    /**
     * 创建知识库
     *
     * @param requestParam 创建知识库请求参数
     * @return 知识库ID
     */
    String create(KnowledgeBaseCreateRequest requestParam);

    /**
     * 更新知识库
     *
     * @param requestParam 更新知识库请求参数
     */
    void update(KnowledgeBaseUpdateRequest requestParam);

    /**
     * 重命名知识库
     *
     * @param kbId         知识库ID
     * @param requestParam 重命名请求参数
     */
    void rename(String kbId, KnowledgeBaseUpdateRequest requestParam);

    /**
     * 删除知识库
     *
     * @param kbId 知识库ID
     */
    void delete(String kbId);

    /**
     * 根据ID查询知识库详情
     *
     * @param kbId 知识库ID
     * @return 知识库详细信息
     */
    KnowledgeBaseVO queryById(String kbId);

    /**
     * 分页查询知识库
     *
     * @param requestParam 分页查询请求参数
     * @return 知识库分页结果
     */
    IPage<KnowledgeBaseVO> pageQuery(KnowledgeBasePageRequest requestParam);
}
```

> 说明：`update(...)` 与 ragent 相同——保留在接口上（ragent 中也未挂 Controller，PUT 端点走 `rename`），一比一平移。

### 9.7 `knowledge\service\impl\KnowledgeBaseServiceImpl.java`

```java
package org.example.testrag.knowledge.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.common.mq.producer.MessageQueueProducer;
import org.example.testrag.knowledge.controller.request.KnowledgeBaseCreateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeBasePageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeBaseUpdateRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeBaseVO;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.mq.event.KnowledgeBaseCleanupEvent;
import org.example.testrag.knowledge.service.KnowledgeBaseService;
import org.example.testrag.rag.core.vector.VectorSpaceId;
import org.example.testrag.rag.core.vector.VectorSpaceSpec;
import org.example.testrag.rag.core.vector.VectorStoreAdmin;
import org.example.testrag.rag.service.FileStorageService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeDocumentMapper knowledgeDocumentMapper;
    private final VectorStoreAdmin vectorStoreAdmin;
    private final FileStorageService fileStorageService;
    private final MessageQueueProducer messageQueueProducer;

    @Value("knowledge-base-cleanup_topic${unique-name:}")
    private String cleanupTopic;

    @Transactional
    @Override
    public String create(KnowledgeBaseCreateRequest requestParam) {
        // 名称重复校验
        String name = requestParam.getName().replaceAll("\\s+", "");
        Long count = knowledgeBaseMapper.selectCount(
                new LambdaQueryWrapper<KnowledgeBaseDO>()
                        .eq(KnowledgeBaseDO::getName, name)
                        .eq(KnowledgeBaseDO::getDeleted, 0)
        );
        if (count > 0) {
            throw new ServiceException("知识库名称已存在：" + requestParam.getName());
        }

        // Collection 名重复校验（共享 collection 模型下，向量层不再拦截重复，需在此显式校验）
        Long collectionCount = knowledgeBaseMapper.selectCount(
                new LambdaQueryWrapper<KnowledgeBaseDO>()
                        .eq(KnowledgeBaseDO::getCollectionName, requestParam.getCollectionName())
                        .eq(KnowledgeBaseDO::getDeleted, 0)
        );
        if (collectionCount > 0) {
            throw new ServiceException("Collection 名称已存在：" + requestParam.getCollectionName());
        }

        KnowledgeBaseDO kbDO = KnowledgeBaseDO.builder()
                .name(requestParam.getName())
                .embeddingModel(requestParam.getEmbeddingModel())
                .collectionName(requestParam.getCollectionName())
                .createdBy(UserContext.getUsername())
                .updatedBy(UserContext.getUsername())
                .deleted(0)
                .build();

        knowledgeBaseMapper.insert(kbDO);

        // 在全局知识库桶下建立该知识库目录（幂等），collectionName 即目录名
        fileStorageService.createKnowledgeSpace(requestParam.getCollectionName());

        VectorSpaceSpec spaceSpec = VectorSpaceSpec.builder()
                .spaceId(VectorSpaceId.builder()
                        .logicalName(requestParam.getCollectionName())
                        .build())
                .remark(requestParam.getName())
                .build();
        vectorStoreAdmin.ensureVectorSpace(spaceSpec);

        return String.valueOf(kbDO.getId());
    }

    @Override
    public void update(KnowledgeBaseUpdateRequest requestParam) {
        KnowledgeBaseDO kb = knowledgeBaseMapper.selectById(requestParam.getId());
        if (kb == null || kb.getDeleted() != null && kb.getDeleted() == 1) {
            throw new ClientException("知识库不存在：" + requestParam.getId());
        }

        if (StringUtils.hasText(requestParam.getEmbeddingModel())
                && !requestParam.getEmbeddingModel().equals(kb.getEmbeddingModel())) {

            Long docCount = knowledgeDocumentMapper.selectCount(
                    new LambdaQueryWrapper<KnowledgeDocumentDO>()
                            .eq(KnowledgeDocumentDO::getKbId, requestParam.getId())
                            .gt(KnowledgeDocumentDO::getChunkCount, 0)
                            .eq(KnowledgeDocumentDO::getDeleted, 0)
            );
            if (docCount > 0) {
                throw new ClientException("知识库已存在向量化文档，不允许修改嵌入模型");
            }

            kb.setEmbeddingModel(requestParam.getEmbeddingModel());
        }

        if (StringUtils.hasText(requestParam.getName())) {
            kb.setName(requestParam.getName());
        }

        kb.setUpdatedBy(UserContext.getUsername());
        knowledgeBaseMapper.updateById(kb);
    }

    @Override
    public void rename(String kbId, KnowledgeBaseUpdateRequest requestParam) {
        KnowledgeBaseDO kb = knowledgeBaseMapper.selectById(kbId);
        if (kb == null || kb.getDeleted() != null && kb.getDeleted() == 1) {
            throw new ClientException("知识库不存在");
        }

        if (!StringUtils.hasText(requestParam.getName())) {
            throw new ClientException("知识库名称不能为空");
        }

        // 名称重复校验（排除当前知识库）
        String name = requestParam.getName().replaceAll("\\s+", "");
        Long count = knowledgeBaseMapper.selectCount(
                Wrappers.lambdaQuery(KnowledgeBaseDO.class)
                        .eq(KnowledgeBaseDO::getName, name)
                        .ne(KnowledgeBaseDO::getId, kbId)
                        .eq(KnowledgeBaseDO::getDeleted, 0)
        );
        if (count > 0) {
            throw new ServiceException("知识库名称已存在：" + requestParam.getName());
        }

        kb.setName(requestParam.getName());
        kb.setUpdatedBy(UserContext.getUsername());
        knowledgeBaseMapper.updateById(kb);

        log.info("成功重命名知识库, kbId={}, newName={}", kbId, requestParam.getName());
    }

    @Override
    public void delete(String kbId) {
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(kbId);
        if (kbDO == null || kbDO.getDeleted() != null && kbDO.getDeleted() == 1) {
            throw new ClientException("知识库不存在");
        }

        Long docCount = knowledgeDocumentMapper.selectCount(
                Wrappers.lambdaQuery(KnowledgeDocumentDO.class)
                        .eq(KnowledgeDocumentDO::getKbId, kbId)
                        .eq(KnowledgeDocumentDO::getDeleted, 0)
        );
        if (docCount != null && docCount > 0) {
            throw new ClientException("当前知识库下还有文档，请删除文档");
        }

        String operator = UserContext.getUsername();
        KnowledgeBaseCleanupEvent event = KnowledgeBaseCleanupEvent.builder()
                .kbId(kbId)
                .collectionName(kbDO.getCollectionName())
                .operator(operator)
                .build();

        // 事务消息：本地事务软删知识库，提交后由消费者异步回收底层物理资源（向量空间 / bucket / 残留向量）
        messageQueueProducer.sendInTransaction(
                cleanupTopic,
                kbId,
                "知识库删除清理",
                event,
                arg -> {
                    kbDO.setUpdatedBy(operator);
                    int rows = knowledgeBaseMapper.deleteById(kbDO);
                    if (rows == 0) {
                        throw new ClientException("知识库不存在或已删除");
                    }
                }
        );
    }

    @Override
    public KnowledgeBaseVO queryById(String kbId) {
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(kbId);
        if (kbDO == null || kbDO.getDeleted() != null && kbDO.getDeleted() == 1) {
            throw new ClientException("知识库不存在");
        }
        return BeanUtil.toBean(kbDO, KnowledgeBaseVO.class);
    }

    @Override
    public IPage<KnowledgeBaseVO> pageQuery(KnowledgeBasePageRequest requestParam) {
        LambdaQueryWrapper<KnowledgeBaseDO> queryWrapper = Wrappers.lambdaQuery(KnowledgeBaseDO.class)
                .like(StringUtils.hasText(requestParam.getName()), KnowledgeBaseDO::getName, requestParam.getName())
                .eq(KnowledgeBaseDO::getDeleted, 0)
                .orderByDesc(KnowledgeBaseDO::getUpdateTime);

        Page<KnowledgeBaseDO> page = new Page<>(requestParam.getCurrent(), requestParam.getSize());
        IPage<KnowledgeBaseDO> result = knowledgeBaseMapper.selectPage(page, queryWrapper);
        Map<String, Long> docCountMap = new HashMap<>();
        if (CollUtil.isNotEmpty(result.getRecords())) {
            List<String> kbIds = result.getRecords().stream()
                    .map(KnowledgeBaseDO::getId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            if (!kbIds.isEmpty()) {
                List<Map<String, Object>> rows = knowledgeDocumentMapper.selectMaps(
                        Wrappers.query(KnowledgeDocumentDO.class)
                                .select("kb_id", "COUNT(1) AS doc_count")
                                .in("kb_id", kbIds)
                                .eq("deleted", 0)
                                .groupBy("kb_id")
                );
                for (Map<String, Object> row : rows) {
                    Object kbIdValue = row.get("kb_id");
                    Object countValue = row.get("doc_count");
                    if (kbIdValue == null || countValue == null) {
                        continue;
                    }
                    docCountMap.put(kbIdValue.toString(), ((Number) countValue).longValue());
                }
            }
        }
        return result.convert(each -> {
            KnowledgeBaseVO vo = BeanUtil.toBean(each, KnowledgeBaseVO.class);
            Long docCount = docCountMap.get(each.getId());
            vo.setDocumentCount(docCount != null ? docCount : 0L);
            return vo;
        });
    }
}
```

> 相对 ragent 的唯一删减：`@LogRecord(...)` 审计注解与 `bizChangeLogContext.put(...)` 快照调用（testrag 尚无审计模块，详见第 12 节），业务逻辑零改动。

---

## 10. knowledge 模块：MQ 清理链路（新增，3 个文件）

### 10.1 `knowledge\mq\event\KnowledgeBaseCleanupEvent.java`

```java
package org.example.testrag.knowledge.mq.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 知识库删除清理任务事件
 * 负责异步回收知识库独占的底层物理资源（向量空间 / bucket / 残留向量）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeBaseCleanupEvent implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 知识库 ID
     */
    private String kbId;

    /**
     * 知识库 collection 名称（同时也是 bucket 名）
     */
    private String collectionName;

    /**
     * 操作人
     */
    private String operator;
}
```

### 10.2 `knowledge\mq\KnowledgeBaseCleanupConsumer.java`

```java
package org.example.testrag.knowledge.mq;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.common.mq.MessageWrapper;
import org.example.testrag.knowledge.mq.event.KnowledgeBaseCleanupEvent;
import org.example.testrag.rag.core.vector.VectorStoreAdmin;
import org.example.testrag.rag.service.FileStorageService;
import org.springframework.stereotype.Component;

/**
 * 知识库删除清理 MQ 消费者
 * 负责异步回收知识库独占的底层物理资源：向量数据、bucket
 * <p>
 * 各清理项 best-effort 互不影响，存在失败项则抛异常触发重试；所有操作均幂等，重试安全
 * <p>
 * 注：ragent 消费者中还有 ES 关键词索引 / LightRAG 图谱清理（惰性 ObjectProvider），
 * 待 testrag 对应组件落地后按同样方式接入
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = "knowledge-base-cleanup_topic${unique-name:}",
        consumerGroup = "knowledge-base-cleanup_cg${unique-name:}"
)
public class KnowledgeBaseCleanupConsumer implements RocketMQListener<MessageWrapper<KnowledgeBaseCleanupEvent>> {

    private final VectorStoreAdmin vectorStoreAdmin;
    private final FileStorageService fileStorageService;

    @Override
    public void onMessage(MessageWrapper<KnowledgeBaseCleanupEvent> message) {
        KnowledgeBaseCleanupEvent event = message.getBody();
        String collectionName = event.getCollectionName();

        log.info("[消费者] 开始清理知识库物理资源，kbId={}, collectionName={}", event.getKbId(), collectionName);

        boolean allSucceeded = true;

        try {
            vectorStoreAdmin.dropVectorSpace(collectionName);
        } catch (Exception e) {
            allSucceeded = false;
            log.error("清理向量空间失败，collectionName={}", collectionName, e);
        }

        try {
            fileStorageService.deleteKnowledgeSpace(collectionName);
        } catch (Exception e) {
            allSucceeded = false;
            log.error("删除知识库存储目录失败，namespace={}", collectionName, e);
        }

        if (!allSucceeded) {
            throw new ServiceException("知识库物理资源清理存在失败项，触发重试");
        }
    }
}
```

### 10.3 `knowledge\mq\KnowledgeBaseCleanupTransactionChecker.java`

```java
package org.example.testrag.knowledge.mq;

import cn.hutool.json.JSONUtil;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.mq.MessageWrapper;
import org.example.testrag.common.mq.producer.DelegatingTransactionListener;
import org.example.testrag.common.mq.producer.TransactionChecker;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper;
import org.example.testrag.knowledge.mq.event.KnowledgeBaseCleanupEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 知识库删除清理事务消息回查器
 * <p>
 * 按 topic 注册，Broker 回查时可路由到任意实例，通过查询 DB 中知识库是否已逻辑删除判断本地事务是否已提交
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeBaseCleanupTransactionChecker implements TransactionChecker {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DelegatingTransactionListener transactionListener;

    @Value("knowledge-base-cleanup_topic${unique-name:}")
    private String cleanupTopic;

    @PostConstruct
    public void init() {
        transactionListener.registerChecker(cleanupTopic, this);
    }

    @Override
    public boolean check(MessageWrapper<?> message) {
        log.info("[事务回查] 知识库删除清理，消息体：{}", JSONUtil.toJsonStr(message));

        KnowledgeBaseCleanupEvent event = (KnowledgeBaseCleanupEvent) message.getBody();
        // 逻辑删除后 selectById 不可见；查不到即视为本地事务（软删知识库）已提交
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(event.getKbId());
        return kbDO == null;
    }
}
