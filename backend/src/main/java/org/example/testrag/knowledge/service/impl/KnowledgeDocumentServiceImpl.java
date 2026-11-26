package org.example.testrag.knowledge.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.common.mq.producer.MessageQueueProducer;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.DocumentRef;
import org.example.testrag.core.ingest.IngestionKernel;
import org.example.testrag.core.ingest.IngestionOutcome;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.core.ingest.sink.ChunkIndexWriter;
import org.example.testrag.core.parser.registry.ParserRegistry;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentPageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUpdateRequest;
import org.example.testrag.knowledge.config.KnowledgeScheduleProperties;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUploadRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentChunkLogVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentSearchVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentVO;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeChunkDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentChunkLogDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeChunkMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentChunkLogMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.enums.DocumentStatus;
import org.example.testrag.knowledge.enums.ProcessMode;
import org.example.testrag.knowledge.enums.SourceType;
import org.example.testrag.knowledge.handler.RemoteFileFetcher;
import org.example.testrag.knowledge.ingestion.IngestionSpec;
import org.example.testrag.knowledge.ingestion.IngestionSpecCodec;
import org.example.testrag.knowledge.mq.event.KnowledgeDocumentChunkEvent;
import org.example.testrag.knowledge.schedule.CronScheduleHelper;
import org.example.testrag.knowledge.service.KnowledgeChunkService;
import org.example.testrag.knowledge.service.KnowledgeDocumentScheduleService;
import org.example.testrag.knowledge.service.KnowledgeDocumentService;
import org.example.testrag.knowledge.support.VectorTargetResolver;
import org.example.testrag.rag.core.vector.VectorStoreService;
import org.example.testrag.rag.dto.StoredFileDTO;
import org.example.testrag.rag.service.FileStorageService;
import org.example.testrag.rag.util.DisplayType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库文档服务实现
 * <p>含 Page2 文档 CRUD 与阶段 6.4 的「开始分块」异步链路
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeDocumentServiceImpl implements KnowledgeDocumentService {

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final IngestionSpecCodec ingestionSpecCodec;
    private final FileStorageService fileStorageService;
    private final KnowledgeDocumentChunkLogMapper chunkLogMapper;
    private final ParserRegistry parserRegistry;
    private final IngestionKernel ingestionKernel;
    private final ChunkIndexWriter chunkIndexWriter;
    private final VectorTargetResolver vectorTargetResolver;
    private final MessageQueueProducer messageQueueProducer;
    private final TransactionOperations transactionOperations;
    private final KnowledgeDocumentScheduleService scheduleService;
    private final KnowledgeScheduleProperties scheduleProperties;
    private final RemoteFileFetcher remoteFileFetcher;
    private final KnowledgeChunkService knowledgeChunkService;
    private final VectorStoreService vectorStoreService;
    private final KnowledgeChunkMapper chunkMapper;

    @Value("knowledge-document-chunk_topic${unique-name:}")
    private String chunkTopic;

    @Override
    public IPage<KnowledgeDocumentVO> page(String kbId, KnowledgeDocumentPageRequest requestParam) {
        // requestParam 继承 Page，直接作为分页参数传入
        // deleted 条件由 MyBatis-Plus 逻辑删除自动追加，无需手写
        LambdaQueryWrapper<KnowledgeDocumentDO> queryWrapper = Wrappers.lambdaQuery(KnowledgeDocumentDO.class)
                .eq(KnowledgeDocumentDO::getKbId, kbId)
                .like(requestParam.getKeyword() != null && !requestParam.getKeyword().isBlank(),
                        KnowledgeDocumentDO::getDocName, requestParam.getKeyword())
                .eq(requestParam.getStatus() != null && !requestParam.getStatus().isBlank(),
                        KnowledgeDocumentDO::getStatus, requestParam.getStatus())
                .orderByDesc(KnowledgeDocumentDO::getCreateTime);

        Page<KnowledgeDocumentDO> page = new Page<>(requestParam.getCurrent(), requestParam.getSize());
        IPage<KnowledgeDocumentVO> result = documentMapper.selectPage(page, queryWrapper)
                .convert(this::toVO);

        List<String> docIds = result.getRecords().stream()
                .map(KnowledgeDocumentVO::getId)
                .collect(Collectors.toList());
        Set<String> editedDocIds = findEditedDocIds(docIds);
        result.getRecords().forEach(vo -> vo.setChunksEdited(editedDocIds.contains(vo.getId())));

        return result;
    }

    @Override
    public KnowledgeDocumentVO get(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }
        return toVO(documentDO);
    }

    @Override
    public String preview(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }
        // 展示类型判定：仅 markdown 走文本预览，其余（PDF/图片等）由源文件端点直出
        if (DisplayType.from(documentDO.getFileType()) != DisplayType.MARKDOWN) {
            throw new ClientException("仅支持预览 markdown 格式文档");
        }
        try (InputStream in = fileStorageService.openStream(documentDO.getFileUrl())) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (ClientException e) {
            throw e;
        } catch (Exception e) {
            throw new ClientException("读取文档内容失败: " + e.getMessage());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeDocumentVO upload(String kbId, KnowledgeDocumentUploadRequest requestParam, MultipartFile file) {
        // 知识库存在校验
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(kbId);
        if (kbDO == null) {
            throw new ClientException("知识库不存在");
        }

        SourceType sourceType = SourceType.normalize(requestParam.getSourceType());
        // 来源+调度校验（file 类型跳过 schedule，URL 本版暂不支持）
        validateSourceAndSchedule(sourceType, requestParam);
        // 摄取配置校验前置到第一个副作用前：一旦落了对象再抛异常，存储里就留下孤儿文件
        ProcessModeConfig modeConfig = resolveProcessModeConfig(requestParam);
        // 落对象存储（FILE 分支）+ 类型检测
        StoredFileDTO stored = resolveStoredFile(kbDO.getCollectionName(), sourceType,
                requestParam.getSourceLocation(), file);

        // 前置拦截：与分块阶段同一套 MIME 路由，无解析器的类型直接拒绝，不落库不发 MQ；
        // 此时对象已落盘，拒绝前一并回收，避免存储里留下孤儿
        if (!parserRegistry.canParse(stored.getMimeType())) {
            fileStorageService.deleteByUrl(stored.getUrl());
            throw new ClientException("暂不支持的文件类型：" + stored.getDetectedType());
        }

        KnowledgeDocumentDO documentDO = KnowledgeDocumentDO.builder()
                .kbId(kbId)
                .docName(stored.getOriginalFilename())
                .enabled(1)
                .chunkCount(0)
                .fileUrl(stored.getUrl())
                .fileType(stored.getDetectedType())
                .mimeType(stored.getMimeType())
                .fileSize(stored.getSize())
                .status(DocumentStatus.PENDING.getCode())
                .sourceType(sourceType.getValue())
                .sourceLocation(SourceType.URL == sourceType
                        ? trimToNull(requestParam.getSourceLocation()) : null)
                .scheduleEnabled(isScheduleEnabled(sourceType, requestParam) ? 1 : 0)
                .scheduleCron(isScheduleEnabled(sourceType, requestParam)
                        ? trimToNull(requestParam.getScheduleCron()) : null)
                .processMode(modeConfig.processMode().getValue())
                .ingestionSpec(modeConfig.ingestionSpec())
                .pipelineId(modeConfig.pipelineId())
                .createdBy(UserContext.getUsername())
                .updatedBy(UserContext.getUsername())
                .build();
        documentMapper.insert(documentDO);

        return toVO(documentDO);
    }

    @Override
    public void startChunk(String docId) {
        KnowledgeDocumentDO beforeDO = documentMapper.selectById(docId);
        if (beforeDO == null) {
            throw new ClientException("文档不存在");
        }
        KnowledgeDocumentChunkEvent event = KnowledgeDocumentChunkEvent.builder()
                .docId(docId)
                .operator(UserContext.getUsername())
                .build();

        messageQueueProducer.sendInTransaction(
                chunkTopic,
                docId,
                "文档分块",
                event,
                arg -> {
                    // 条件更新：仅当当前状态不是 RUNNING 时才置 RUNNING，天然拦住并发重复触发；
                    // Wrapper 更新不触发 updateTime 自动填充，显式刷新
                    int updated = documentMapper.update(
                            new LambdaUpdateWrapper<KnowledgeDocumentDO>()
                                    .set(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
                                    .set(KnowledgeDocumentDO::getUpdatedBy, event.getOperator())
                                    .set(KnowledgeDocumentDO::getUpdateTime, new Date())
                                    .eq(KnowledgeDocumentDO::getId, docId)
                                    .ne(KnowledgeDocumentDO::getStatus, DocumentStatus.RUNNING.getCode())
                    );
                    if (updated == 0) {
                        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
                        if (documentDO == null) {
                            throw new ClientException("文档不存在");
                        }
                        throw new ClientException("文档分块操作正在进行中，请稍后再试");
                    }
                    KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
                    event.setKbId(documentDO.getKbId());
                    scheduleService.upsertSchedule(documentDO);
                }
        );
    }

    @Override
    public void executeChunk(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            log.warn("文档不存在，跳过分块任务, docId={}", docId);
            return;
        }

        runChunkTask(documentDO);
    }

    /**
     * 执行一次完整分块任务：写 running 日志 → 五步摄取 → 成功/失败回填状态与日志
     * <p>全程无事务包裹：摄取是长耗时外部调用，落库事务边界在 {@link ChunkIndexWriter} 内部
     */
    private void runChunkTask(KnowledgeDocumentDO documentDO) {
        String docId = documentDO.getId();
        ProcessMode processMode = ProcessMode.normalize(documentDO.getProcessMode());
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        VectorTarget target = vectorTargetResolver.resolve(kbDO);
        IngestionSpec spec = ingestionSpecCodec.read(documentDO.getIngestionSpec());
        DocumentRef doc = documentRef(documentDO);

        KnowledgeDocumentChunkLogDO chunkLog = KnowledgeDocumentChunkLogDO.builder()
                .docId(docId)
                .status(DocumentStatus.RUNNING.getCode())
                .processMode(processMode.getValue())
                .parseProfile(spec.parseProfile().getCode())
                .pipelineId(documentDO.getPipelineId())
                .startTime(new Date())
                .build();
        chunkLogMapper.insert(chunkLog);

        long totalStartTime = System.currentTimeMillis();
        long extractDuration = 0;
        long chunkDuration = 0;
        long embedDuration = 0;
        long persistDuration = 0;

        try {
            // 管道模式暂停服务：数据通道未落地，此处显式失败，不静默改用默认分块配置
            if (ProcessMode.PIPELINE == processMode) {
                throw new ClientException("管道模式暂不可用，请改用直接分块：docId=" + docId);
            }

            IngestionOutcome outcome = ingestionKernel.run(doc, readFileBytes(documentDO), spec, target);
            extractDuration = outcome.timings().parseMillis();
            chunkDuration = outcome.timings().chunkMillis();
            embedDuration = outcome.timings().embedMillis();
            persistDuration = outcome.timings().indexMillis();
            int savedCount = outcome.chunkCount();
            // 回填字节探测出的真实 MIME；展示用的 file_type 仍由扩展名决定，两者互不导出
            refreshMimeType(docId, outcome.mimeType());

            markChunkSucceeded(docId, savedCount);
            long totalDuration = System.currentTimeMillis() - totalStartTime;
            updateChunkLog(chunkLog.getId(), DocumentStatus.SUCCESS.getCode(), savedCount,
                    extractDuration, chunkDuration, embedDuration, persistDuration, totalDuration, null);
        } catch (Exception e) {
            log.error("文档分块任务执行失败：docId={}", docId, e);
            markChunkFailed(docId);
            long totalDuration = System.currentTimeMillis() - totalStartTime;
            updateChunkLog(chunkLog.getId(), DocumentStatus.FAILED.getCode(), 0,
                    extractDuration, chunkDuration, embedDuration, persistDuration, totalDuration, e.getMessage());
        }
    }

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

    private DocumentRef documentRef(KnowledgeDocumentDO documentDO) {
        return new DocumentRef(documentDO.getId(), documentDO.getKbId(), documentDO.getDocName());
    }

    private void markChunkSucceeded(String docId, int chunkCount) {
        documentMapper.updateById(KnowledgeDocumentDO.builder()
                .id(docId)
                .chunkCount(chunkCount)
                .status(DocumentStatus.SUCCESS.getCode())
                .updatedBy(UserContext.getUsername())
                .build());
    }

    private void markChunkFailed(String docId) {
        // 用独立小事务回填失败状态：外层已吞掉异常，此处若也失败则日志先行、状态尽力
        transactionOperations.executeWithoutResult(status -> {
            KnowledgeDocumentDO update = new KnowledgeDocumentDO();
            update.setId(docId);
            update.setStatus(DocumentStatus.FAILED.getCode());
            update.setUpdatedBy(UserContext.getUsername());
            documentMapper.updateById(update);
        });
    }

    private void refreshMimeType(String docId, String mimeType) {
        if (!StringUtils.hasText(mimeType)) {
            return;
        }
        documentMapper.updateById(KnowledgeDocumentDO.builder().id(docId).mimeType(mimeType).build());
    }

    private byte[] readFileBytes(KnowledgeDocumentDO documentDO) {
        try (InputStream is = fileStorageService.openStream(documentDO.getFileUrl())) {
            return is.readAllBytes();
        } catch (Exception e) {
            throw new ServiceException("读取文件内容失败：docId=" + documentDO.getId());
        }
    }

    private void updateChunkLog(String logId, String status, int chunkCount, long extractDuration,
                                long chunkDuration, long embedDuration, long persistDuration,
                                long totalDuration, String errorMessage) {
        KnowledgeDocumentChunkLogDO update = KnowledgeDocumentChunkLogDO.builder()
                .id(logId)
                .status(status)
                .chunkCount(chunkCount)
                .extractDuration(extractDuration)
                .chunkDuration(chunkDuration)
                .embedDuration(embedDuration)
                .persistDuration(persistDuration)
                .totalDuration(totalDuration)
                .errorMessage(errorMessage)
                .endTime(new Date())
                .build();
        chunkLogMapper.updateById(update);
    }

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

    /** 处理模式配置解析：CHUNK 用 codec 归一化 ingestionSpec，PIPELINE 桩 */
    private ProcessModeConfig resolveProcessModeConfig(KnowledgeDocumentUploadRequest request) {
        ProcessMode processMode = ProcessMode.normalize(request.getProcessMode());
        if (ProcessMode.CHUNK == processMode) {
            return new ProcessModeConfig(processMode, ingestionSpecCodec.normalize(request.getIngestionSpec()), null);
        }
        // PIPELINE：数据通道模块未就绪
        throw new ClientException("Pipeline 模式暂未实现，数据通道模块未就绪");
    }

    /** 落对象存储：FILE 走 fileStorageService.upload，URL 走 remoteFileFetcher（桩） */
    private StoredFileDTO resolveStoredFile(String collectionName, SourceType sourceType,
                                            String sourceLocation, MultipartFile file) {
        if (SourceType.FILE == sourceType) {
            if (file == null || file.isEmpty()) {
                throw new ClientException("上传文件不能为空");
            }
            return fileStorageService.upload(collectionName, file);
        }
        // URL：远程拉取
        return remoteFileFetcher.fetchAndStore(collectionName, sourceLocation);
    }

    private boolean isScheduleEnabled(SourceType sourceType, KnowledgeDocumentUploadRequest request) {
        return SourceType.URL == sourceType
                && request.getScheduleEnabled() != null
                && request.getScheduleEnabled();
    }

    /** 去空白后空串转 null（替代 hutool StrUtil.trimToNull，不引入新依赖） */
    private static String trimToNull(String str) {
        if (str == null) {
            return null;
        }
        String trimmed = str.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 处理模式配置（内部 record） */
    private record ProcessModeConfig(ProcessMode processMode, String ingestionSpec, String pipelineId) {
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(String docId, KnowledgeDocumentUpdateRequest requestParam) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }

        // 状态守卫：分块运行中禁止修改，避免与异步分块链路竞态改坏状态机
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块中，无法修改");
        }

        // docName 必填校验
        String docName = requestParam == null ? null : requestParam.getDocName();
        if (!StringUtils.hasText(docName)) {
            throw new ClientException("文档名称不能为空");
        }

        LambdaUpdateWrapper<KnowledgeDocumentDO> updateWrapper = Wrappers.lambdaUpdate(KnowledgeDocumentDO.class)
                .eq(KnowledgeDocumentDO::getId, documentDO.getId())
                .set(KnowledgeDocumentDO::getDocName, docName.trim())
                .set(KnowledgeDocumentDO::getUpdatedBy, UserContext.getUsername());

        // 处理模式切换（传了 processMode 才动）
        if (StringUtils.hasText(requestParam.getProcessMode())) {
            ProcessMode processMode = ProcessMode.normalize(requestParam.getProcessMode());
            updateWrapper.set(KnowledgeDocumentDO::getProcessMode, processMode.getValue());

            if (ProcessMode.CHUNK == processMode) {
                // CHUNK：ingestionSpec 经 codec 校验归一化后落库；pipelineId 清空
                String spec = ingestionSpecCodec.normalize(requestParam.getIngestionSpec());
                // setSql + {0} 占位做参数绑定（防 SQL 注入），CAST AS jsonb 把 text 转 jsonb 列
                updateWrapper.setSql("ingestion_spec = CAST({0} AS jsonb)", spec);
                updateWrapper.set(KnowledgeDocumentDO::getPipelineId, null);
            } else {
                // PIPELINE：数据通道模块未就绪
                throw new ClientException("Pipeline 模式暂未实现，数据通道模块未就绪");
            }
        }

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

        scheduleService.deleteByDocId(docId);

        // 分块日志物理删除（无逻辑删除列）
        chunkLogMapper.delete(Wrappers.lambdaQuery(KnowledgeDocumentChunkLogDO.class)
                .eq(KnowledgeDocumentChunkLogDO::getDocId, docId));

        // 逻辑删除（MyBatis-Plus deleteById 配合 @TableLogic 执行 UPDATE set deleted=1）
        documentDO.setDeleted(1);
        documentDO.setUpdatedBy(UserContext.getUsername());
        documentMapper.deleteById(documentDO);

        // 一次调用覆盖全部落点：关系库块与向量都在扇出里，未来加索引后端也自动跟随
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        chunkIndexWriter.deleteDocument(vectorTargetResolver.resolve(kbDO), documentRef(documentDO));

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

    /**
     * DO → VO
     * <p>enabled 从 Integer(0/1) 手动转为 Boolean（与 testrag 现有约定一致）；
     * ingestionSpec 第一版直接透传字符串；chunksEdited 第一版不填充（随页面3 补）
     */
    private KnowledgeDocumentVO toVO(KnowledgeDocumentDO documentDO) {
        KnowledgeDocumentVO vo = new KnowledgeDocumentVO();
        vo.setId(documentDO.getId());
        vo.setKbId(documentDO.getKbId());
        vo.setDocName(documentDO.getDocName());
        vo.setSourceType(documentDO.getSourceType());
        vo.setSourceLocation(documentDO.getSourceLocation());
        vo.setScheduleEnabled(documentDO.getScheduleEnabled());
        vo.setScheduleCron(documentDO.getScheduleCron());
        vo.setEnabled(Integer.valueOf(1).equals(documentDO.getEnabled()));
        vo.setChunkCount(documentDO.getChunkCount());
        vo.setFileUrl(documentDO.getFileUrl());
        vo.setFileType(documentDO.getFileType());
        vo.setFileSize(documentDO.getFileSize());
        vo.setProcessMode(documentDO.getProcessMode());
        vo.setIngestionSpec(documentDO.getIngestionSpec());
        vo.setPipelineId(documentDO.getPipelineId());
        vo.setStatus(documentDO.getStatus());
        vo.setCreatedBy(documentDO.getCreatedBy());
        vo.setUpdatedBy(documentDO.getUpdatedBy());
        vo.setCreateTime(documentDO.getCreateTime());
        vo.setUpdateTime(documentDO.getUpdateTime());
        // chunksEdited 不在此逐条填充，由 page() 统一批量回填，避免 N+1
        return vo;
    }

    @Override
    public void enable(String docId, boolean enabled) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }

        // 禁止在文档分块运行时修改
        if (DocumentStatus.RUNNING.getCode().equals(documentDO.getStatus())) {
            throw new ClientException("文档正在分块中，无法修改");
        }

        // 如果已经是目标状态，直接返回（幂等，无审计跳过语义）
        int targetEnabled = enabled ? 1 : 0;
        if (documentDO.getEnabled() != null && documentDO.getEnabled() == targetEnabled) {
            return;
        }

        // 提前查知识库，两个分支都需要，避免重复查询
        KnowledgeBaseDO kbDO = knowledgeBaseMapper.selectById(documentDO.getKbId());
        if (kbDO == null) {
            throw new ClientException("知识库不存在");
        }
        String collectionName = kbDO.getCollectionName();

        // 启用时：embed 耗时较长，在事务外提前执行，避免长事务占用连接
        List<EmbeddedChunk> vectorChunks = Collections.emptyList();
        if (enabled) {
            // 向量文本取库里那份，不用展示文本重新组装——否则章节路径与表格 KV 渲染会静默丢失
            vectorChunks = knowledgeChunkService.embedPersistedChunks(docId, vectorTargetResolver.resolve(kbDO));
            if (CollUtil.isEmpty(vectorChunks)) {
                log.warn("启用文档时未找到任何 Chunk，仅更新启用状态并跳过向量重建，docId={}", docId);
            }
        }

        final List<EmbeddedChunk> finalEmbeddedChunks = vectorChunks;
        transactionOperations.executeWithoutResult(status -> {
            documentDO.setEnabled(targetEnabled);
            documentDO.setUpdatedBy(UserContext.getUsername());
            documentMapper.updateById(documentDO);
            scheduleService.syncScheduleIfExists(documentDO);
            knowledgeChunkService.updateEnabledByDocId(docId, kbDO.getId(), enabled);

            if (!enabled) {
                vectorStoreService.deleteDocumentVectors(collectionName, docId);
            } else if (CollUtil.isNotEmpty(finalEmbeddedChunks)) {
                vectorStoreService.indexDocumentChunks(collectionName, docId, finalEmbeddedChunks);
            }
        });
    }

    /**
     * 找出分页结果中「分块被人工编辑过」的文档 ID
     * <p>
     * 判定口径：分块 update_time 比 create_time 晚 1 秒以上，即视为被人工编辑过
     */
    private Set<String> findEditedDocIds(List<String> docIds) {
        if (docIds == null || docIds.isEmpty()) {
            return Collections.emptySet();
        }
        QueryWrapper<KnowledgeChunkDO> wrapper = new QueryWrapper<>();
        wrapper.select("DISTINCT doc_id")
                .in("doc_id", docIds)
                .apply("update_time > create_time + INTERVAL '1 second'");
        return chunkMapper.selectObjs(wrapper).stream()
                .map(String::valueOf)
                .collect(Collectors.toSet());
    }

    @Override
    public List<KnowledgeDocumentSearchVO> search(String keyword, int limit) {
        if (!StringUtils.hasText(keyword)) {
            return Collections.emptyList();
        }

        // limit 夹取到 [1, 20]，防前端传负值或超大值
        int size = Math.min(Math.max(limit, 1), 20);
        Page<KnowledgeDocumentDO> page = new Page<>(1, size);
        // deleted 条件由 MyBatis-Plus 逻辑删除自动追加，无需手写
        LambdaQueryWrapper<KnowledgeDocumentDO> queryWrapper = Wrappers.lambdaQuery(KnowledgeDocumentDO.class)
                .like(KnowledgeDocumentDO::getDocName, keyword)
                .orderByDesc(KnowledgeDocumentDO::getUpdateTime);
        List<KnowledgeDocumentDO> records = documentMapper.selectPage(page, queryWrapper).getRecords();

        List<KnowledgeDocumentSearchVO> result = records.stream()
                .map(this::toSearchVO)
                .collect(Collectors.toList());
        if (result.isEmpty()) {
            return result;
        }

        // 回填知识库名：先收集去重 kbId，再批量查一次，避免 N+1
        Set<String> kbIds = result.stream()
                .map(KnowledgeDocumentSearchVO::getKbId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (kbIds.isEmpty()) {
            return result;
        }
        List<KnowledgeBaseDO> bases = knowledgeBaseMapper.selectByIds(kbIds);
        if (bases == null || bases.isEmpty()) {
            return result;
        }
        Map<String, String> nameMap = bases.stream()
                .collect(Collectors.toMap(KnowledgeBaseDO::getId, KnowledgeBaseDO::getName, (a, b) -> a));
        result.forEach(item -> item.setKbName(nameMap.get(item.getKbId())));
        return result;
    }

    @Override
    public IPage<KnowledgeDocumentChunkLogVO> getChunkLogs(String docId, Page<KnowledgeDocumentChunkLogVO> page) {
        Page<KnowledgeDocumentChunkLogDO> mpPage = new Page<>(page.getCurrent(), page.getSize());
        LambdaQueryWrapper<KnowledgeDocumentChunkLogDO> queryWrapper = Wrappers.lambdaQuery(KnowledgeDocumentChunkLogDO.class)
                .eq(KnowledgeDocumentChunkLogDO::getDocId, docId)
                .orderByDesc(KnowledgeDocumentChunkLogDO::getCreateTime);
        IPage<KnowledgeDocumentChunkLogDO> result = chunkLogMapper.selectPage(mpPage, queryWrapper);

        Page<KnowledgeDocumentChunkLogVO> voPage = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        voPage.setRecords(result.getRecords().stream()
                .map(this::toChunkLogVO)
                .collect(Collectors.toList()));
        return voPage;
    }

    private KnowledgeDocumentSearchVO toSearchVO(KnowledgeDocumentDO documentDO) {
        KnowledgeDocumentSearchVO vo = new KnowledgeDocumentSearchVO();
        vo.setId(documentDO.getId());
        vo.setKbId(documentDO.getKbId());
        vo.setDocName(documentDO.getDocName());
        return vo;
    }

    private KnowledgeDocumentChunkLogVO toChunkLogVO(KnowledgeDocumentChunkLogDO logDO) {
        KnowledgeDocumentChunkLogVO vo = new KnowledgeDocumentChunkLogVO();
        vo.setId(logDO.getId());
        vo.setDocId(logDO.getDocId());
        vo.setStatus(logDO.getStatus());
        vo.setProcessMode(logDO.getProcessMode());
        vo.setParseProfile(logDO.getParseProfile());
        vo.setPipelineId(logDO.getPipelineId());
        // pipelineName 需 IngestionPipeline 模块解析，后置（见诚实标注）
        vo.setExtractDuration(logDO.getExtractDuration());
        vo.setChunkDuration(logDO.getChunkDuration());
        vo.setEmbedDuration(logDO.getEmbedDuration());
        vo.setPersistDuration(logDO.getPersistDuration());
        vo.setTotalDuration(logDO.getTotalDuration());
        vo.setChunkCount(logDO.getChunkCount());
        vo.setErrorMessage(logDO.getErrorMessage());
        vo.setStartTime(logDO.getStartTime());
        vo.setEndTime(logDO.getEndTime());
        vo.setCreateTime(logDO.getCreateTime());
        Long totalDuration = logDO.getTotalDuration();
        if (totalDuration != null) {
            vo.setOtherDuration(Math.max(0, getOther(logDO, totalDuration)));
        }
        return vo;
    }

    /**
     * 计算"其他耗时"：总耗时减去已记录的分阶段耗时
     * <p>pipeline 模式只记分块 + 持久化；chunk 模式记提取 + 分块 + 嵌入 + 持久化
     */
    private static long getOther(KnowledgeDocumentChunkLogDO logDO, Long totalDuration) {
        boolean pipelineMode = ProcessMode.PIPELINE.getValue().equalsIgnoreCase(logDO.getProcessMode());
        long extract = logDO.getExtractDuration() == null ? 0 : logDO.getExtractDuration();
        long chunk = logDO.getChunkDuration() == null ? 0 : logDO.getChunkDuration();
        long embed = logDO.getEmbedDuration() == null ? 0 : logDO.getEmbedDuration();
        long persist = logDO.getPersistDuration() == null ? 0 : logDO.getPersistDuration();
        return pipelineMode
                ? totalDuration - chunk - persist
                : totalDuration - extract - chunk - embed - persist;
    }
}
