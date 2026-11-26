# 复刻提示词：文档搜索（功能14）+ 分块日志（功能15）
## 0. 任务目标
补齐页面2 最后两个只读端点，一比一复刻 ragent：

- 功能14 搜索 ：`GET /knowledge-base/docs/search?keyword=&limit=` →`Result<List<KnowledgeDocumentSearchVO>>` ，按文档名模糊匹配 + 回填知识库名，最多 20 条
- 功能15 分块日志 ：`GET /knowledge-base/docs/{docId}/chunk-logs` →`Result<IPage<KnowledgeDocumentChunkLogVO>>` ，按文档分页查日志 + 计算`otherDuration`
均为 纯读 、无副作用、无事务、无`@LogRecord` 。

## 0.1 前置依赖
依赖 状态 `documentMapper` /`knowledgeBaseMapper` ✅ 已就绪 `ProcessMode` （`PIPELINE.getValue()` ） ✅ 已就绪 `t_knowledge_document_chunk_log` 表 ❌ 需新建 （本步建） `chunkLogMapper` /`ChunkLogDO` /`ChunkLogVO` /`SearchVO` ❌ 需新建 `IngestionPipeline` 模块（解析 pipelineName） ❌ 未实现 → 诚实留空（见 §6.1）

## 1. 文件清单
# 文件 动作 1 `resources/db/t_knowledge_document_chunk_log.sql` 新增（建表） 2 `knowledge/dao/entity/KnowledgeDocumentChunkLogDO.java` 新增 3 `knowledge/dao/mapper/KnowledgeDocumentChunkLogMapper.java` 新增 4 `knowledge/controller/vo/KnowledgeDocumentChunkLogVO.java` 新增 5 `knowledge/controller/vo/KnowledgeDocumentSearchVO.java` 新增 6 `knowledge/service/KnowledgeDocumentService.java` 改（加 2 方法） 7 `knowledge/service/impl/KnowledgeDocumentServiceImpl.java` 改（加字段 + 2 方法 + 3 私有方法 + imports） 8 `knowledge/controller/KnowledgeDocumentController.java` 改（加 2 端点 + imports）

## 2. 文件 1：resources/db/t_knowledge_document_chunk_log.sql（新增）
镜像 testrag 现有`db/t_knowledge_document.sql` 风格（`IF NOT EXISTS` +`COMMENT ON TABLE` ），列与 ragent`schema_pg.sql` 完全对齐； 该表不做逻辑删除 （ragent 亦无`deleted` 列，保持一比一）。

SQL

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

`-- 知识库文档分块日志表（t_knowledge_document_chunk_log）
-- 记录每次分块执行（chunk / pipeline 两模式）的状态与分阶段耗时，供页面2「分块日志」展示
-- 该表无逻辑删除（与 ragent 一致）
CREATE TABLE IF NOT EXISTS t_knowledge_document_chunk_log (
    id               VARCHAR(20)  NOT NULL PRIMARY KEY,
    doc_id           VARCHAR(20)  NOT NULL,
    status           VARCHAR(16)  NOT NULL,
    process_mode     VARCHAR(16),
    parse_profile    VARCHAR(16),
    pipeline_id      VARCHAR(20),
    extract_duration BIGINT,
    chunk_duration   BIGINT,
    embed_duration   BIGINT,
    persist_duration BIGINT,
    total_duration   BIGINT,
    chunk_count      INTEGER,
    error_message    TEXT,
    start_time       TIMESTAMP,
    end_time         TIMESTAMP,
    create_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_doc_id_log ON t_knowledge_document_chunk_log (doc_id);
COMMENT ON TABLE t_knowledge_document_chunk_log IS '知识库文档分块日志表';`

## 3. 文件 2：knowledge/dao/entity/KnowledgeDocumentChunkLogDO.java（新增）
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
90
91
92
93
94
95
96
97
98
99
100
101
102
103
104

`package org.example.testrag.knowledge.dao.entity;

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
 * 知识库文档分块日志实体
 * <p>无逻辑删除字段（与 ragent 一致）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_knowledge_document_chunk_log")
public class KnowledgeDocumentChunkLogDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 文档 ID
     */
    private String docId;

    /**
     * 执行状态：running / success / failed
     */
    private String status;

    /**
     * 处理模式：chunk / pipeline
     */
    private String processMode;

    /**
     * 解析档位（仅 chunk 模式）：排障时用于确认这篇文档走的是快速档还是保真档
     */
    private String parseProfile;

    /**
     * Pipeline ID（仅 pipeline 模式）
     */
    private String pipelineId;

    /**
     * 文本提取耗时（毫秒）
     */
    private Long extractDuration;

    /**
     * 分块耗时（毫秒）
     */
    private Long chunkDuration;

    /**
     * 嵌入 API 耗时（毫秒）
     */
    private Long embedDuration;

    /**
     * DB 持久化耗时（毫秒）
     */
    private Long persistDuration;

    /**
     * 总耗时（毫秒）
     */
    private Long totalDuration;

    /**
     * 生成的分块数量
     */
    private Integer chunkCount;

    /**
     * 错误信息
     */
    private String errorMessage;

    /**
     * 开始时间
     */
    private Date startTime;

    /**
     * 结束时间
     */
    private Date endTime;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}`

## 4. 文件 3：knowledge/dao/mapper/KnowledgeDocumentChunkLogMapper.java（新增）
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

`package org.example.testrag.knowledge.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentChunkLogDO;

/**
 * 知识库文档分块日志 Mapper
 */
public interface KnowledgeDocumentChunkLogMapper extends BaseMapper<KnowledgeDocumentChunkLogDO> {
}`
 依赖：mapper 扫描包需覆盖`org.example.testrag.knowledge.dao.mapper` （testrag 现有 Mapper 已在此包，故沿用同一`@MapperScan` ，无需额外配置）。
## 5. 文件 4：knowledge/controller/vo/KnowledgeDocumentChunkLogVO.java（新增）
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
90
91
92
93
94

`package org.example.testrag.knowledge.controller.vo;

import lombok.Data;

import java.util.Date;

/**
 * 知识库文档分块日志 VO
 */
@Data
public class KnowledgeDocumentChunkLogVO {

    private String id;

    private String docId;

    /**
     * 执行状态：running / success / failed
     */
    private String status;

    /**
     * 处理模式：chunk / pipeline
     */
    private String processMode;

    /**
     * 分块策略（仅 chunk 模式）
     */
    private String parseProfile;

    /**
     * Pipeline ID（仅 pipeline 模式）
     */
    private String pipelineId;

    /**
     * Pipeline 名称（仅 pipeline 模式）
     * <p>依赖 IngestionPipeline 模块解析，当前未实现，留空
     */
    private String pipelineName;

    /**
     * 文本提取耗时（毫秒）
     */
    private Long extractDuration;

    /**
     * 分块耗时（毫秒）
     */
    private Long chunkDuration;

    /**
     * 嵌入 API 耗时（毫秒）
     */
    private Long embedDuration;

    /**
     * DB 持久化耗时（毫秒）
     */
    private Long persistDuration;

    /**
     * 其他耗时（毫秒）
     */
    private Long otherDuration;

    /**
     * 总耗时（毫秒）
     */
    private Long totalDuration;

    /**
     * 生成的分块数量
     */
    private Integer chunkCount;

    /**
     * 错误信息
     */
    private String errorMessage;

    /**
     * 开始时间
     */
    private Date startTime;

    /**
     * 结束时间
     */
    private Date endTime;

    private Date createTime;
}`

## 6. 文件 5：knowledge/controller/vo/KnowledgeDocumentSearchVO.java（新增）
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

`package org.example.testrag.knowledge.controller.vo;

import lombok.Data;

/**
 * 文档搜索返回对象
 */
@Data
public class KnowledgeDocumentSearchVO {

    /**
     * 文档 ID
     */
    private String id;

    /**
     * 知识库 ID
     */
    private String kbId;

    /**
     * 文档名称
     */
    private String docName;

    /**
     * 知识库名称
     */
    private String kbName;
}`

## 7. 文件 6：knowledge/service/KnowledgeDocumentService.java（加接口方法）
新增 import ：

Java

1
2
3
4
5

`import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentChunkLogVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentSearchVO;

import java.util.List;`

新增方法 （追加到接口末尾）：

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

`    /**
     * 搜索文档：按文档名模糊匹配，回填知识库名，最多返回 20 条
     *
     * @param keyword 关键字（空则返回空列表）
     * @param limit   期望条数（夹取到 [1, 20]）
     */
    List<KnowledgeDocumentSearchVO> search(String keyword, int limit);

    /**
     * 分页查询文档的分块日志（含分阶段耗时与 otherDuration 计算）
     *
     * @param docId 文档 ID
     * @param page  分页参数
     */
    IPage<KnowledgeDocumentChunkLogVO> getChunkLogs(String docId, Page<KnowledgeDocumentChunkLogVO> page);`

## 8. 文件 7：knowledge/service/impl/KnowledgeDocumentServiceImpl.java
新增 import （追加到现有 import 区）：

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

`import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentChunkLogVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentSearchVO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentChunkLogDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentChunkLogMapper;
import org.example.testrag.knowledge.enums.ProcessMode;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;`

新增字段 （放在`fileStorageService` 之后）：

Java

1

`    private final KnowledgeDocumentChunkLogMapper chunkLogMapper;`

新增方法 （追加到类末尾、`toVO` 之后）：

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
90
91
92
93
94
95
96
97
98
99
100
101
102
103

`    @Override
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
    }`

## 9. 文件 8：knowledge/controller/KnowledgeDocumentController.java
新增 import （追加）：

Java

1
2
3
4
5
6

`import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentChunkLogVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentSearchVO;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;`

新增两个端点 （追加到类末尾）：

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

`    /**
     * 搜索文档（全局检索建议，最多返回 20 条）
     */
    @GetMapping("/knowledge-base/docs/search")
    public Result<List<KnowledgeDocumentSearchVO>> search(@RequestParam(value = "keyword", required = false) String keyword,
                                                          @RequestParam(value = "limit", defaultValue = "8") int limit) {
        return Results.success(documentService.search(keyword, limit));
    }

    /**
     * 查询文档分块日志列表
     */
    @GetMapping("/knowledge-base/docs/{docId}/chunk-logs")
    public Result<IPage<KnowledgeDocumentChunkLogVO>> getChunkLogs(@PathVariable String docId,
                                                                   Page<KnowledgeDocumentChunkLogVO> page) {
        return Results.success(documentService.getChunkLogs(docId, page));
    }`

## 10. 诚实标注（未就绪 / 边界）
1. pipelineName 留空（依赖未就绪） ：ragent 的`getChunkLogs` 会用`ingestionPipelineMapper.selectByIds(...)` 回填 pipelineName；testrag 无`IngestionPipeline` 模块，故`toChunkLogVO` 中 pipelineName 置空 （已注释标明）。当前`pipeline_id` 也基本为 null（PIPELINE 模式未落地），影响面极小；待 pipeline 模块就绪后补这段回填即可。
2. 搜索不手写 deleted 条件 ：ragent 显式写了`.eq(getDeleted, 0)` ；testrag 靠`@TableLogic` 自动追加（既有约定）， 语义等价 ，非简化。
3. DO→VO 用显式映射 ：ragent 用`BeanUtil.toBean` （Hutool）；testrag 沿用现有`toVO` 手写映射约定，字段逐一赋值， 逻辑等价 。
4. `selectByIds` 版本提醒 ：`knowledgeBaseMapper.selectByIds(Set)` 需 MyBatis-Plus ≥ 3.5.7；若你的版本较老，改用`selectBatchIds(kbIds)` （行为一致）。
5. 分块日志当前无数据 ：分块链路（阶段6）未实现，建表后该接口会返回空页——属正常，非缺陷；数据由后续`startChunk` 写入。
6. `/knowledge-base/docs/search` 与`{docId}` 路由 ：与既有`/knowledge-base/docs/ingestion-spec-schema` 同属"字面量优先于路径变量"，Spring 匹配字面量`search` ，不会与`/knowledge-base/docs/{docId}` 冲突（与 ragent 一致）。
7. 无鉴权处理 ：沿用现状，与 ragent 一致。