package org.example.testrag.knowledge.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.knowledge.controller.request.KnowledgeBaseCreateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeBasePageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeBaseUpdateRequest;
import org.example.testrag.knowledge.controller.vo.EmbeddingModelVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeBaseVO;
import org.example.testrag.knowledge.service.KnowledgeGraphSyncService;
import org.example.testrag.knowledge.service.KnowledgeBaseService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识库控制器
 * 提供知识库的增删改查等基础操作接口
 */
@RestController
@RequiredArgsConstructor
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeGraphSyncService knowledgeGraphSyncService;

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

    /**
     * 查询系统可用的嵌入模型候选列表（创建知识库时下拉选择）
     */
    @GetMapping("/knowledge-base/embedding-models")
    public Result<List<EmbeddingModelVO>> listEmbeddingModels() {
        return Results.success(knowledgeBaseService.listEmbeddingModels());
    }

    /**
     * 将知识库已有 Chunk 补录到 LightRAG，用于开启图谱前已入库的存量文档。
     */
    @PostMapping("/knowledge-base/{kb-id}/graph/sync")
    public Result<KnowledgeGraphSyncService.GraphSyncResult> syncKnowledgeGraph(
            @PathVariable("kb-id") String kbId) {
        return Results.success(knowledgeGraphSyncService.syncKnowledgeBase(kbId));
    }
}
