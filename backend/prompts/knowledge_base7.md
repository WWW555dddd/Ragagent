# 功能8 · 文档上传完整复刻提示词（upload 逻辑完整 + 存储桩替）
## 范围与依赖坎
层 状态 处理 upload 方法逻辑（校验/归一化/入库/状态机） ✅ 完整不简化 本步给出 `SemaphoreInitializer` （Redisson 信号量初始化） 🆕 本步补 复用 Redis `fileStorageService.upload` （落对象存储+类型检测） 🟡 桩替 log + 占位 url， 真实 RustFS S3 接入作为下一步 （需 objectStorageClient+Tika+DisplayType） `parserRegistry.canParse` （类型白名单拒） ⏭️ 6.1 桩版去掉校验（TODO） URL 上传分支（remoteFileFetcher） ⏭️ 桩抛"URL 上传暂未实现" PIPELINE 分支（ingestionPipelineService） ⏭️ 桩抛"暂未实现"（同 update） schedule 校验（CronScheduleHelper） ⏭️ 6.6 file 类型跳过，TODO `@LogRecord` /bizChangeLogContext ❌ 永久不引入 不含

## pom 引入 redisson（依赖管理已声明，仅需引依赖）
在 pom.xml`<dependencies>` 追加：

XML

1
2
3
4

`<dependency>
    <groupId>org.redisson</groupId>
    <artifactId>redisson-spring-boot-starter</artifactId>
</dependency>`
 redisson-spring-boot-starter 自动复用`spring.data.redis` 配置装配`RedissonClient` ，无需额外配置。
## 文件 1：RagSemaphoreProperties（配置类，绑定 yml 的 rag.semaphore）
`knowledge/config/RagSemaphoreProperties.java`

Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25

`package org.example.testrag.knowledge.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "rag.semaphore")
public class RagSemaphoreProperties {

    private PermitExpirableConfig documentUpload;

    @Data
    public static class PermitExpirableConfig {
        /** 信号量名（Redis key） */
        private String name;
        /** 最大并发数 */
        private int maxConcurrent;
        /** 获取许可最大等待秒数 */
        private int maxWaitSeconds;
        /** 许可租约秒数（超时自动归还） */
        private int leaseSeconds;
    }
}`

## 文件 2：SemaphoreInitializer（启动时初始化上传信号量）
`knowledge/config/SemaphoreInitializer.java`

Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30

`package org.example.testrag.knowledge.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RPermitExpirableSemaphore;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * 文档上传信号量初始化器
 * <p>启动期把信号量许可数设为配置值，超时未归还的许可自动释放（防宕机占用）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SemaphoreInitializer {

    private final RedissonClient redissonClient;
    private final RagSemaphoreProperties semaphoreProperties;

    @PostConstruct
    public void documentUploadSemaphoreInitialize() {
        RagSemaphoreProperties.PermitExpirableConfig config = semaphoreProperties.getDocumentUpload();
        RPermitExpirableSemaphore semaphore = redissonClient.getPermitExpirableSemaphore(config.getName());
        semaphore.setPermits(config.getMaxConcurrent());
        log.info("Initialized document upload semaphore: name={}, maxConcurrent={}",
                config.getName(), config.getMaxConcurrent());
    }
}`

## 文件 3：StoredFileDTO（落盘结果数据结构，完整移植）
`rag/dto/StoredFileDTO.java`

Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21

`package org.example.testrag.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class StoredFileDTO {
    /** 存储 URL（对象存储 key 或占位） */
    private String url;
    /** 检测出的文件类型（展示用，按扩展名得出） */
    private String detectedType;
    /** MIME 类型 */
    private String mimeType;
    private Long size;
    private String originalFilename;
}`

## 文件 4：FileStorageService 加 upload 方法签名
`rag/service/FileStorageService.java` 追加：

Java

1
2
3
4
5
6
7
8
9

`    /**
     * 上传文件到知识库空间
     * <p>第一版为桩实现（不真实落盘），RustFS S3 client 接入后补真实存储+Tika 类型检测
     *
     * @param namespace 知识库命名空间（collectionName）
     * @param file      上传文件
     * @return 落盘结果（url/detectedType/mimeType/size/originalFilename）
     */
    StoredFileDTO upload(String namespace, MultipartFile file);`

补 import：`org.springframework.web.multipart.MultipartFile` +`org.example.testrag.rag.dto.StoredFileDTO` 。

## 文件 5：LoggingFileStorageService 补 upload 桩实现
`rag/service/impl/LoggingFileStorageService.java` 追加：

Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36

`    @Override
    public StoredFileDTO upload(String namespace, MultipartFile file) {
        String originalFilename = file.getOriginalFilename();
        String extension = resolveExtension(originalFilename);
        String key = namespace + "/" + originalFilename;
        log.warn("upload 桩实现（RustFS 客户端未接入），namespace={}, key={}, size={}",
                namespace, key, file.getSize());
        // TODO 接入 RustFS S3 client 后补：objectStorageClient.streamPut(kbBucket, key, is, size, mimeType)
        return StoredFileDTO.builder()
                .url("stub://" + key)
                .detectedType(extension)
                .mimeType(resolveMimeType(extension))
                .size(file.getSize())
                .originalFilename(originalFilename)
                .build();
    }

    private String resolveExtension(String filename) {
        if (filename == null || !filename.contains(".")) {
            return "unknown";
        }
        return filename.substring(filename.lastIndexOf('.') + 1).toLowerCase();
    }

    private String resolveMimeType(String extension) {
        return switch (extension) {
            case "md", "markdown" -> "text/markdown";
            case "txt" -> "text/plain";
            case "pdf" -> "application/pdf";
            case "doc", "docx" -> "application/msword";
            case "xls", "xlsx" -> "application/vnd.ms-excel";
            case "csv" -> "text/csv";
            case "html", "htm" -> "text/html";
            default -> "application/octet-stream";
        };
    }`

## 文件 6：KnowledgeDocumentUploadRequest（完整移植）
`knowledge/controller/request/KnowledgeDocumentUploadRequest.java`

Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35

`package org.example.testrag.knowledge.controller.request;

import lombok.Data;

/**
 * 文档上传请求
 * <p>sourceType=file 走 multipart 上传；sourceType=url 走远程拉取（本版暂不支持）
 */
@Data
public class KnowledgeDocumentUploadRequest {

    /** 来源类型：file / url */
    private String sourceType;

    /** 来源位置（URL，sourceType=url 时必填） */
    private String sourceLocation;

    /** 是否开启定时拉取（依赖调度模块 6.6，本版 TODO） */
    private Boolean scheduleEnabled;

    /** 定时表达式 cron（同上） */
    private String scheduleCron;

    /** 处理模式：chunk / pipeline（pipeline 本版暂不支持） */
    private String processMode;

    /**
     * 摄取配置 JSON，仅 processMode=chunk 时有效
     * <p>形如 {"parseProfile":"fast","maxChars":512,"overlapChars":64}，缺省走系统默认预算
     */
    private String ingestionSpec;

    /** Pipeline ID（processMode=pipeline 时必填，本版暂不支持） */
    private String pipelineId;
}`

## 文件 7：Service 接口加 upload 签名
`knowledge/service/KnowledgeDocumentService.java` 追加：

Java

1
2
3
4
5
6
7
8
9

`    /**
     * 上传文档（落对象存储 + 入库）
     *
     * @param kbId         知识库 ID
     * @param requestParam 上传请求参数
     * @param file         上传文件（sourceType=file 时必填）
     * @return 文档详情
     */
    KnowledgeDocumentVO upload(String kbId, KnowledgeDocumentUploadRequest requestParam, MultipartFile file);`

补 import：`MultipartFile` 、`KnowledgeDocumentUploadRequest` 。

## 文件 8：ServiceImpl 加 upload + 辅助方法
`KnowledgeDocumentServiceImpl` 注入`knowledgeBaseMapper` 、`ingestionSpecCodec` （已有）：

Java

1
2
3
4

`private final KnowledgeDocumentMapper documentMapper;
private final org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper knowledgeBaseMapper;
private final IngestionSpecCodec ingestionSpecCodec;
private final FileStorageService fileStorageService;`

upload 方法 + 辅助方法（核心逻辑完整不简化）：

Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54
55
56
57
58
59
60
61
62
63
64
65
66
67
68
69
70
71
72
73
74
75
76
77
78
79
80
81
82
83
84
85
86
87
88
89

`    @Override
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

        // TODO [阶段6.1] parserRegistry.canParse(stored.getMimeType()) —— 解析器框架就绪后补类型白名单校验
        //   无解析器的类型应 deleteByUrl + 拒绝，避免落库后到分块才炸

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
                        ? StrUtil.trimToNull(requestParam.getSourceLocation()) : null)
                .scheduleEnabled(isScheduleEnabled(sourceType, requestParam) ? 1 : 0)
                .scheduleCron(isScheduleEnabled(sourceType, requestParam)
                        ? StrUtil.trimToNull(requestParam.getScheduleCron()) : null)
                .processMode(modeConfig.processMode().getValue())
                .ingestionSpec(modeConfig.ingestionSpec())
                .pipelineId(modeConfig.pipelineId())
                .createdBy(UserContext.getUsername())
                .updatedBy(UserContext.getUsername())
                .build();
        documentMapper.insert(documentDO);

        return toVO(documentDO);
    }

    /** 来源+调度校验：URL 必填 sourceLocation；schedule 依赖 CronScheduleHelper（6.6）本版跳过 */
    private void validateSourceAndSchedule(SourceType sourceType, KnowledgeDocumentUploadRequest request) {
        String sourceLocation = StrUtil.trimToNull(request.getSourceLocation());
        if (SourceType.URL == sourceType && !StringUtils.hasText(sourceLocation)) {
            throw new ClientException("来源地址不能为空");
        }
        // TODO [阶段6.6] scheduleCron 校验（CronScheduleHelper.isIntervalLessThan）—— 调度模块就绪后补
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
        // URL：远程拉取未就绪
        throw new ClientException("URL 上传暂未实现，远程拉取模块未就绪");
    }

    private boolean isScheduleEnabled(SourceType sourceType, KnowledgeDocumentUploadRequest request) {
        return SourceType.URL == sourceType
                && request.getScheduleEnabled() != null
                && request.getScheduleEnabled();
    }

    /** 处理模式配置（内部 record） */
    private record ProcessModeConfig(ProcessMode processMode, String ingestionSpec, String pipelineId) {
    }`

补 import：

Java

1
2
3
4
5
6
7
8
9

`import cn.hutool.core.util.StrUtil;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUploadRequest;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.enums.DocumentStatus;
import org.example.testrag.knowledge.enums.ProcessMode;
import org.example.testrag.knowledge.enums.SourceType;
import org.example.testrag.rag.dto.StoredFileDTO;
import org.example.testrag.rag.service.FileStorageService;
import org.springframework.web.multipart.MultipartFile;`
 注：`KnowledgeDocumentDO` 需有`@Builder` （testrag DO 若没有则加，或改用 setter）。`toVO` 是 page/get 那步已写的方法。
## 文件 9：Controller 加 upload 端点
`KnowledgeDocumentController` 追加：

Java

1
2
3
4
5
6
7
8
9

`    /**
     * 上传文档（multipart/form-data）
     */
    @PostMapping("/knowledge-base/{kb-id}/docs/upload")
    public Result<KnowledgeDocumentVO> upload(@PathVariable(value = "kb-id") String kbId,
                                               KnowledgeDocumentUploadRequest requestParam,
                                               @RequestPart("file") MultipartFile file) {
        return Results.success(documentService.upload(kbId, requestParam, file));
    }`

补 import：`PostMapping` 、`RequestPart` 、`MultipartFile` 、`KnowledgeDocumentUploadRequest` 。

## 关键技术点
1. 校验前置到第一个副作用前 （核心，完整保留）：`resolveProcessModeConfig` （含`ingestionSpecCodec.normalize` ）在`resolveStoredFile` （落对象存储）之前。一旦落了对象再抛异常，存储里留下孤儿文件。纯校验一律前置
2. ingestionSpec 归一化落库 ：`ingestionSpecCodec.normalize(rawJson)` 在 upload 时就做校验+规整化，落库的是规整 JSON（而非前端原始形状）。空入参返回 null（列留空=走默认）
3. fileUrl/ fileType/ mimeType 三字段分工 ：`fileUrl` =存储位置、`fileType` =展示用类型（扩展名）、`mimeType` =真实 MIME（解析路由用）。三者不混——preview 判`fileType` 是否 markdown，分块按`mimeType` 路由解析器
4. 状态机初始 PENDING ：新文档`status=PENDING` ，等`startChunk` 才转`RUNNING` 。upload 只入库不触发分块
5. sourceType/sourceLocation/schedule 字段 ：file 类型 sourceLocation 置 null、schedule 置 0/null；URL 类型才填。`isScheduleEnabled` 守卫——只有 URL+scheduleEnabled=true 才写 schedule 字段
6. SemaphoreInitializer 启动期初始化 ：`setPermits(maxConcurrent)` 在`@PostConstruct` 执行，Redis 重启后许可数重置。`RPermitExpirableSemaphore` 的许可带租约（leaseSeconds），宕机占用超时自动归还。 注意 ：upload 方法本身不获取/释放信号量——那是横切 filter 层的职责（UploadRateLimitFilter），本步只初始化
7. `@Transactional` ：upload 涉及对象存储落盘 + DB insert。注意：对象存储操作不在 DB 事务内回滚（S3 无事务），故 ragent 把"落盘→校验 canParse→insert"设计成"落盘前先校验配置，落盘后若 canParse 拒就 deleteByUrl 兜底"。桩版无 canParse 故无此问题