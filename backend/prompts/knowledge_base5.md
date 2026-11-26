

# 功能11 · 文档删除（delete）完整复刻提示词

## 关键发现（与认知校正）
ragent 的**文档 delete 是同步级联清理，不走事务消息**（事务消息只在知识库 delete 用）。所以本功能**不涉及** MQ producer / 事件类 / TransactionChecker——那套是知识库删除的。文档 delete 在一个事务里同步完成：DB 软删 + 删文件。

## 依赖就绪情况
| 依赖 | 状态 | 处理 |
|---|---|---|
| `documentMapper` / `DocumentStatus` / `UserContext` / `ClientException` | ✅ 已有 | 直接用 |
| `fileStorageService.deleteByUrl`（删对象存储文件） | 🟡 接口没此方法 | **本步补**：interface 加方法 + 桩 impl |
| `scheduleService.deleteByDocId`（删调度任务） | ⏭️ 调度模块（6.6）未就绪 | TODO 后置 |
| `chunkLogMapper.delete`（删分块日志） | ⏭️ 表/mapper 未建 | TODO 后置（分块链路就绪后补） |
| `chunkIndexWriter.deleteDocument` + `knowledgeBaseMapper`（删向量） | ⏭️ 向量写入层（6.3）未就绪 | TODO 后置 |
| `@LogRecord` / `bizChangeLogContext` | ❌ 永久不引入 | 完全不含 |

> 3 项 TODO 级联清理在第一版无副作用：未分块 → 无日志/向量可删；file 文档 → 无调度任务。**核心删除 + 文件清理完整保留**。

## 文件 1：FileStorageService interface 加方法

`rag/service/FileStorageService.java` 追加：
```java
    /**
     * 按 fileUrl 删除单个存储对象（best-effort：调用方吞异常）
     * <p>第一版为桩实现，RustFS S3 client 接入后补真实删除
     *
     * @param fileUrl 文件存储 URL（即 KnowledgeDocumentDO.fileUrl）
     */
    void deleteByUrl(String fileUrl);
```

## 文件 2：LoggingFileStorageService 补桩实现

`rag/service/impl/LoggingFileStorageService.java` 追加：
```java
    @Override
    public void deleteByUrl(String fileUrl) {
        log.warn("deleteByUrl 桩实现（RustFS 客户端未接入），fileUrl={}", fileUrl);
        // TODO 接入 RustFS S3 client 后补：按 fileUrl 解析 bucket+key，s3Client.deleteObject(...)
    }
```

## 文件 3：Service 接口加 delete 签名

`knowledge/service/KnowledgeDocumentService.java` 追加：
```java
    /**
     * 删除文档（逻辑删除 + 同步清理存储文件）
     * <p>分块运行中禁止删除；级联清理（分块日志/向量/调度）随依赖模块就绪后补
     *
     * @param docId 文档 ID
     */
    void delete(String docId);
```

## 文件 4：ServiceImpl 加 delete + deleteStoredFileQuietly

`KnowledgeDocumentServiceImpl` 注入 `FileStorageService`，构造器改为：
```java
private final KnowledgeDocumentMapper documentMapper;
private final IngestionSpecCodec ingestionSpecCodec;
private final FileStorageService fileStorageService;
```

追加 delete 方法 + 私有辅助方法：
```java
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }

        // 状态守卫：分块运行中禁止删除，避免与异步分块链路竞态
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块中，无法删除");
        }

        // TODO [阶段6.6] scheduleService.deleteByDocId(docId) —— 调度模块就绪后补
        // TODO [分块链路] chunkLogMapper.delete(eq docId) —— 分块链路就绪后补（需建 t_knowledge_document_chunk_log + mapper）
        // TODO [阶段6.3] 向量索引清理：knowledgeBaseMapper.selectById(kbId) + chunkIndexWriter.deleteDocument —— 向量写入层就绪后补

        // 逻辑删除（MyBatis-Plus deleteById 配合 @TableLogic 执行 UPDATE set deleted=1）
        documentDO.setDeleted(1);
        documentDO.setUpdatedBy(UserContext.getUsername());
        documentMapper.deleteById(documentDO);

        // best-effort 删对象存储文件，失败只 warn 不阻塞删除事务
        deleteStoredFileQuietly(documentDO);
    }

    /**
     * 尽力删除文档存储文件：空 fileUrl 跳过，异常吞掉只记日志
     * <p>文件清理失败不应回滚 DB 删除（否则删不掉的文档卡死），故放在事务内但自身不抛异常
     */
    private void deleteStoredFileQuietly(KnowledgeDocumentDO documentDO) {
        if (documentDO == null || !StringUtils.hasText(documentDO.getFileUrl())) {
            return;
        }
        try {
            fileStorageService.deleteByUrl(documentDO.getFileUrl());
        } catch (Exception e) {
            log.warn("删除文档存储文件失败, docId={}, fileUrl={}", documentDO.getId(), documentDO.getFileUrl(), e);
        }
    }
```

补 import：
```java
import org.example.testrag.rag.service.FileStorageService;
```
（`DocumentStatus`、`UserContext`、`StringUtils`、`Transactional` 上一步已 import）

> **关于 updatedBy 落库**：`deleteById(DO)` 在 MyBatis-Plus 逻辑删除下执行 `UPDATE set deleted=1 WHERE id=?`，SQL 不含 `updated_by`。若需确保 `updated_by` 落库，改用 `LambdaUpdateWrapper.set(deleted,1).set(updatedBy,username).eq(id,docId)` + `update(wrapper)`。本版跟随 ragent 原样（接受 updatedBy 不落库或靠 MetaObjectHandler 自动填充）。

## 文件 5：Controller 加 DELETE 端点

`KnowledgeDocumentController` 追加：
```java
    /**
     * 删除文档（逻辑删除）
     */
    @DeleteMapping("/knowledge-base/docs/{docId}")
    public Result<Void> delete(@PathVariable String docId) {
        documentService.delete(docId);
        return Results.success(null);
    }
```
补 import：`DeleteMapping`。

## 关键技术点

1. **状态守卫**：`RUNNING` 命中即抛"分块中无法删除"——与 update 一致，防止删掉正在分块的文档导致异步链路对空

2. **逻辑删除**：`setDeleted(1)` + `deleteById(DO)`。MyBatis-Plus 配合 `@TableLogic` 把 deleteById 转成 `UPDATE set deleted=1`，之后 `selectById` 自动过滤掉。**不物理删 DB 行**，可回溯

3. **文件清理 best-effort**（核心，完整保留）：`deleteStoredFileQuietly` 用 try-catch 吞异常只 `log.warn`。**刻意不放外面抛**——文件删不掉不应回滚 DB 删除（否则存储故障导致文档删不掉，越积越多）。代价是可能泄露孤儿文件，由后续对账清理兜底

4. **`@Transactional(rollbackFor = Exception.class)`**：DB 软删 + 文件清理在同一事务。注意文件清理方法自身不抛异常（吞掉），所以事务正常提交；若未来补的级联清理（chunkLog 等）抛异常，事务才回滚

5. **同步级联 vs 事务消息**：文档 delete 选同步（轻量、单文件清理快），知识库 delete 选事务消息（重、要清整库向量/文件，耗时长需异步）。**两者设计取舍不同，别混用**

