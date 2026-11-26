package org.example.testrag.knowledge.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentPageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUpdateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUploadRequest;
import org.example.testrag.knowledge.controller.vo.IngestionSpecSchemaVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentChunkLogVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentSearchVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentVO;
import org.example.testrag.knowledge.ingestion.IngestionSpecSchemaProvider;
import org.example.testrag.knowledge.service.KnowledgeDocumentService;
import org.example.testrag.rag.service.FileStorageService;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 知识库文档管理控制器
 * <p>第一版只含列表分页 + 详情查询，其余端点随后续阶段补齐
 */
@RestController
@RequiredArgsConstructor
public class KnowledgeDocumentController {

    private final KnowledgeDocumentService documentService;
    private final IngestionSpecSchemaProvider ingestionSpecSchemaProvider;
    private final FileStorageService fileStorageService;

    /**
     * 展示类型 → Content-Type：源文件端点用浏览器内联渲染
     * <p>key 取自 {@code fileType}（= DisplayType.code），未知类型回落 octet-stream
     */
    private static final Map<String, String> CONTENT_TYPE_MAP = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("markdown", "text/markdown"),
            Map.entry("md", "text/markdown"),
            Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv;charset=utf-8"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("svg", "image/svg+xml")
    );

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

    /**
     * 更新文档信息（选择性更新：null 字段保持原值）
     */
    @PutMapping("/knowledge-base/docs/{docId}")
    public Result<Void> update(@PathVariable String docId,
                               @RequestBody KnowledgeDocumentUpdateRequest requestParam) {
        documentService.update(docId, requestParam);
        return Results.success(null);
    }

    /**
     * 删除文档（逻辑删除）
     */
    @DeleteMapping("/knowledge-base/docs/{docId}")
    public Result<Void> delete(@PathVariable String docId) {
        documentService.delete(docId);
        return Results.success(null);
    }

    /**
     * 获取摄取配置表单 schema（前端动态渲染上传弹窗字段）
     */
    @GetMapping("/knowledge-base/docs/ingestion-spec-schema")
    public Result<IngestionSpecSchemaVO> getIngestionSpecSchema() {
        return Results.success(ingestionSpecSchemaProvider.describe());
    }

    /**
     * 上传文档（multipart/form-data）
     */
    @PostMapping("/knowledge-base/{kb-id}/docs/upload")
    public Result<KnowledgeDocumentVO> upload(@PathVariable(value = "kb-id") String kbId,
                                               KnowledgeDocumentUploadRequest requestParam,
                                               @RequestPart("file") MultipartFile file) {
        return Results.success(documentService.upload(kbId, requestParam, file));
    }

    /**
     * 开始分块：抽取文本 → 分块 → 嵌入并写入向量库
     * <p>发 MQ 后立即返回，状态由消费侧异步推进
     */
    @PostMapping("/knowledge-base/docs/{doc-id}/chunk")
    public Result<Void> startChunk(@PathVariable(value = "doc-id") String docId) {
        documentService.startChunk(docId);
        return Results.success(null);
    }

    /**
     * 启用 / 禁用文档
     */
    @PatchMapping("/knowledge-base/docs/{docId}/enable")
    public Result<Void> enable(@PathVariable String docId,
                               @RequestParam("value") boolean enabled) {
        documentService.enable(docId, enabled);
        return Results.success(null);
    }

    /**
     * 预览 markdown 文档内容
     */
    @GetMapping("/knowledge-base/docs/{docId}/preview")
    public Result<String> preview(@PathVariable String docId) {
        return Results.success(documentService.preview(docId));
    }

    /**
     * 获取文档源文件（PDF / 图片等浏览器原生支持的格式直接内联渲染）
     * <p>直接流式写入响应体，绕过统一 Result 包装（返回 void）
     */
    @GetMapping("/knowledge-base/docs/{docId}/file")
    public void file(@PathVariable String docId, HttpServletResponse response) throws Exception {
        KnowledgeDocumentVO doc = documentService.get(docId);
        String fileType = doc.getFileType() != null ? doc.getFileType().toLowerCase() : "";
        String contentType = CONTENT_TYPE_MAP.getOrDefault(fileType, "application/octet-stream");
        response.setContentType(contentType);
        response.setHeader("Content-Disposition",
                "inline; filename=\"" + URLEncoder.encode(doc.getDocName(), StandardCharsets.UTF_8) + "\"");
        try (InputStream in = fileStorageService.openStream(doc.getFileUrl())) {
            StreamUtils.copy(in, response.getOutputStream());
        }
    }

    /**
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
    }
}
