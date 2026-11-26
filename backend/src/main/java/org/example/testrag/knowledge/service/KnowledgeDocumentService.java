package org.example.testrag.knowledge.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentPageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUpdateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeDocumentUploadRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentChunkLogVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentSearchVO;
import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 知识库文档服务接口
 * <p>第一版只含列表分页 + 详情查询，其余能力随后续阶段补齐
 */
public interface KnowledgeDocumentService {

    IPage<KnowledgeDocumentVO> page(String kbId, KnowledgeDocumentPageRequest requestParam);

    KnowledgeDocumentVO get(String docId);

    /**
     * 预览 markdown 文档内容（仅支持展示类型为 markdown 的文档，其余返回 400 语义异常）
     *
     * @param docId 文档 ID
     * @return markdown 原文，前端负责渲染
     */
    String preview(String docId);

    /**
     * 更新文档信息（选择性更新：null 字段保持原值）
     *
     * @param docId        文档 ID
     * @param requestParam 更新请求参数
     */
    void update(String docId, KnowledgeDocumentUpdateRequest requestParam);

    /**
     * 删除文档（逻辑删除 + 同步清理存储文件）
     * <p>分块运行中禁止删除；级联清理（分块日志/向量/调度）随依赖模块就绪后补
     *
     * @param docId 文档 ID
     */
    void delete(String docId);

    /**
     * 上传文档（落对象存储 + 入库）
     *
     * @param kbId         知识库 ID
     * @param requestParam 上传请求参数
     * @param file         上传文件（sourceType=file 时必填）
     * @return 文档详情
     */
    KnowledgeDocumentVO upload(String kbId, KnowledgeDocumentUploadRequest requestParam, MultipartFile file);

    /**
     * 开始文档分片处理（校验状态并发送 MQ 消息，立即返回）
     *
     * @param docId 文档 ID
     */
    void startChunk(String docId);

    /**
     * 执行文档分块（由 MQ 消费者调用）
     * 读取文件 → 完整摄取（解析/分块/向量化/落库）→ 维护状态机与分块日志
     *
     * @param docId 文档 ID
     */
    void executeChunk(String docId);

    /**
     * 启用 / 禁用文档
     *
     * @param docId   文档 ID
     * @param enabled true 启用，false 禁用
     */
    void enable(String docId, boolean enabled);

    /**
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
    IPage<KnowledgeDocumentChunkLogVO> getChunkLogs(String docId, Page<KnowledgeDocumentChunkLogVO> page);
}
