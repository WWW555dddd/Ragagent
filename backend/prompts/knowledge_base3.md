用户拒绝了写文件，明确说"是给我提示词不是直接创建"。所以我应该把提示词直接在回复里以文本形式给出，而不是写入文件。

我已经准备好了所有内容（SQL + 5 个文件的代码）。我直接在回复里输出这个提示词，作为可复制的文本。

context 已高，但我刚准备好的内容就是要交付的，直接输出即可。不切上下文。

我把之前 Write 的内容作为回复正文输出。用户可以自己复制保存。

让我直接输出提示词内容。保持和之前准备的内容一致，但不调用 Write 工具。

我应该简洁地开场，然后给出完整的 SQL + 提示词。用户要"继续执行上述任务"，即给 SQL + 功能7/9 提示词。

直接输出。我不创建文件，只给文本。
明白，直接给你提示词文本，你自己保存。

---

# Phase 1 · 文档列表 + 详情（功能7 + 功能9）复刻提示词

## 目标
在 testrag 后端实现知识库文档管理的两个只读端点（一比一复刻 ragent，适配 testrag 包名与约定）：
- **功能7**：分页查询文档列表 — `GET /knowledge-base/{kb-id}/docs`
- **功能9**：查询文档详情 — `GET /knowledge-base/docs/{docId}`

## 已就绪前置（无需改动）
- `KnowledgeDocumentDO` / `KnowledgeDocumentMapper` / `JsonbTypeHandler` 已存在
- `Results` / `Result` / `ClientException` / `GlobalExceptionHandler` 已存在
- MyBatis-Plus 分页插件 + 逻辑删除已配置（`deleted` 自动过滤）

## 与 ragent 的有意简化（避免引入未就绪依赖）
1. **不查 `chunksEdited`**：依赖 `t_knowledge_chunk` 表（页面3），返回 `null`
2. **不引 `IngestionSpecCodec`**：toVO 直接透传 `ingestionSpec`，codec 随功能6 补
3. **不引 `@LogRecord`**：testrag 无 mzt-biz-log，变更审计后续统一补
4. **`deleted` 条件省略**：靠 MyBatis-Plus 逻辑删除自动过滤

## 要新建的 5 个文件（包名 `org.example.testrag.knowledge.*`）

### Step 1 · KnowledgeDocumentPageRequest.java
`knowledge/controller/request/KnowledgeDocumentPageRequest.java`

```java
package org.example.testrag.knowledge.controller.request;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 知识库文档分页查询请求参数
 *
 * <p>继承 MyBatis-Plus {@link Page}，current（页码，默认 1）与 size（每页条数，默认 10）
 * 由 Spring MVC 自动绑定，仅需额外声明 status / keyword 字段。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class KnowledgeDocumentPageRequest extends Page {

    /** 文档状态过滤：pending / running / failed / success（非空时精确匹配） */
    private String status;

    /** 关键词：非空时对 doc_name 做 LIKE 模糊匹配 */
    private String keyword;
}
```

### Step 2 · KnowledgeDocumentVO.java
`knowledge/controller/vo/KnowledgeDocumentVO.java`

```java
package org.example.testrag.knowledge.controller.vo;

import lombok.Data;

import java.util.Date;

/**
 * 知识库文档视图对象
 */
@Data
public class KnowledgeDocumentVO {

    private String id;
    private String kbId;
    private String docName;
    private String sourceType;
    private String sourceLocation;
    private Integer scheduleEnabled;
    private String scheduleCron;
    private Boolean enabled;
    private Integer chunkCount;
    private String fileUrl;
    private String fileType;
    private Long fileSize;
    private String processMode;
    private String ingestionSpec;
    private String pipelineId;
    private String status;
    private String createdBy;
    private String updatedBy;
    private Date createTime;
    private Date updateTime;

    /**
     * 是否存在被手工编辑过的分块
     * <p>第一版暂不填充（依赖 t_knowledge_chunk 表，随页面 3 就绪后补），返回 null
     */
    private Boolean chunksEdited;
}
```

> VO 不暴露 `mimeType`（内部解析路由用，非前端展示字段）；时间用 `java.util.Date` 对齐 DO，避免 BeanUtil 跨类型转换风险。

### Step 3 · KnowledgeDocumentService.java
`knowledge/service/KnowledgeDocumentService.java`

```java
package org.example.testrag.knowledge.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentPageRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentVO;

/**
 * 知识库文档服务接口
 * <p>第一版只含列表分页 + 详情查询，其余能力随后续阶段补齐
 */
public interface KnowledgeDocumentService {

    IPage<KnowledgeDocumentVO> page(String kbId, KnowledgeDocumentPageRequest requestParam);

    KnowledgeDocumentVO get(String docId);
}
```

### Step 4 · KnowledgeDocumentServiceImpl.java
`knowledge/service/impl/KnowledgeDocumentServiceImpl.java`

```java
package org.example.testrag.knowledge.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentPageRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentVO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.service.KnowledgeDocumentService;
import org.springframework.stereotype.Service;

/**
 * 知识库文档服务实现
 * <p>第一版只实现列表分页 + 详情查询
 */
@Service
@RequiredArgsConstructor
public class KnowledgeDocumentServiceImpl implements KnowledgeDocumentService {

    private final KnowledgeDocumentMapper documentMapper;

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

        return documentMapper.selectPage(requestParam, queryWrapper)
                .convert(this::toVO);
    }

    @Override
    public KnowledgeDocumentVO get(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }
        return toVO(documentDO);
    }

    /**
     * DO → VO
     * <p>enabled 从 Integer(0/1) 手动转为 Boolean（与 testrag 现有约定一致）；
     * ingestionSpec 第一版直接透传字符串（codec 随功能6 一并补）；
     * chunksEdited 第一版不填充（随页面3 补）。
     */
    private KnowledgeDocumentVO toVO(KnowledgeDocumentDO documentDO) {
        KnowledgeDocumentVO vo = BeanUtil.toBean(documentDO, KnowledgeDocumentVO.class);
        vo.setEnabled(Integer.valueOf(1).equals(documentDO.getEnabled()));
        return vo;
    }
}
```

**关键技术点**：
- `KnowledgeDocumentPageRequest extends Page`，Spring MVC 自动绑定 `current`/`size`，直接作 `selectPage` 第一参数
- `like`/`eq` 三参重载，第一参 boolean 开关——空值跳过条件，避免 `LIKE '%%'` 全表扫描
- `IPage.convert(this::toVO)` 流式转换 DO→VO
- `enabled` 手动 Integer→Boolean（hutool BeanUtil 对此不保证一致，手动转最稳）
- `selectById` 查不到（含逻辑删除过滤）抛 `ClientException`，由 `GlobalExceptionHandler` 兜底

### Step 5 · KnowledgeDocumentController.java
`knowledge/controller/KnowledgeDocumentController.java`

```java
package org.example.testrag.knowledge.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentPageRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentVO;
import org.example.testrag.knowledge.service.KnowledgeDocumentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库文档管理控制器
 * <p>第一版只含列表分页 + 详情查询，其余端点随后续阶段补齐
 */
@RestController
@RequiredArgsConstructor
public class KnowledgeDocumentController {

    private final KnowledgeDocumentService documentService;

    /**
     * 分页查询文档列表（支持状态 / 关键字过滤）
     */
    @GetMapping("/knowledge-base/{kb-id}/docs")
    public Result<IPage<KnowledgeDocumentVO>> page(@PathVariable(value = "kb-id") String kbId,
                                                    KnowledgeDocumentPageRequest requestParam) {
        return Results.success(documentService.page(kbId, requestParam));
    }

    /**
     * 查询文档详情
     */
    @GetMapping("/knowledge-base/docs/{docId}")
    public Result<KnowledgeDocumentVO> get(@PathVariable String docId) {
        return Results.success(documentService.get(docId));
    }
}
```

**路由冲突说明**：`/knowledge-base/docs/{docId}`（详情，第二段字面量 `docs`）与 `/knowledge-base/{kb-id}/docs`（列表，第三段字面量 `docs`）——Spring MVC 按**字面量优先于路径变量**匹配，不冲突。后续补 `/knowledge-base/docs/search`、`/knowledge-base/docs/ingestion-spec-schema` 同理。

## 验收

### 1. 编译
```
mvn compile
```

### 2. 准备测试数据
```sql
INSERT INTO t_knowledge_document (id, kb_id, doc_name, file_url, file_type, status, created_by)
VALUES ('1900000000000000001', '<你已有的 kb_id>', '测试文档.md', '/tmp/test.md', 'markdown', 'pending', 'admin');
```

### 3. 调接口（带 Sa-Token）
```
curl "http://localhost:8090/knowledge-base/<kb_id>/docs?current=1&size=10" -H "Authorization: <token>"
curl "http://localhost:8090/knowledge-base/<kb_id>/docs?current=1&size=10&keyword=测试&status=pending" -H "Authorization: <token>"
curl "http://localhost:8090/knowledge-base/docs/1900000000000000001" -H "Authorization: <token>"
```

### 4. 验收要点
- 列表返回 `records` + 分页元信息（total/size/current/pages）
- `enabled` 是 `true/false`（Boolean），不是 `1/0`
- `keyword` 为空时不产生 `LIKE '%%'`（看 SQL 日志）
- 逻辑删除的文档不出现
- 不存在的 docId 调详情返回 ClientException
- `chunksEdited` 为 `null`（符合预期）


