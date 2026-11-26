package org.example.testrag.knowledge.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkBatchRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkCreateRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkPageRequest;
import org.example.testrag.knowledge.controller.request.KnowledgeChunkUpdateRequest;
import org.example.testrag.knowledge.controller.vo.KnowledgeChunkVO;

import java.util.List;

/**
 * 知识库分片服务接口
 */
public interface KnowledgeChunkService {

    /**
     * 分页查询指定文档的分片列表
     */
    IPage<KnowledgeChunkVO> pageQuery(String docId, KnowledgeChunkPageRequest requestParam);

    /**
     * 为指定文档新增分片
     */
    KnowledgeChunkVO create(String docId, KnowledgeChunkCreateRequest requestParam);

    /**
     * 更新指定文档的特定分片内容
     */
    void update(String docId, String chunkId, KnowledgeChunkUpdateRequest requestParam);

    /**
     * 删除指定文档的特定分片
     */
    void delete(String docId, String chunkId);

    /**
     * 启用或禁用单个分片
     */
    void enableChunk(String docId, String chunkId, boolean enabled);

    /**
     * 批量启用或禁用文档分片
     *
     * @param requestParam 批量处理请求参数（为空表示操作全部）
     */
    void batchToggleEnabled(String docId, KnowledgeChunkBatchRequest requestParam, boolean enabled);

    /**
     * 根据文档 ID 批量更新所有分片的启用状态
     *
     * @param kbId 知识库 ID（用于日志，避免重复查询）
     */
    void updateEnabledByDocId(String docId, String kbId, boolean enabled);

    /**
     * 把文档已入库的所有分片重新向量化：文档启用时重建向量用
     * <p>
     * 不经过控制层 VO——向量文本是索引侧的内在数据，不对外暴露
     */
    List<EmbeddedChunk> embedPersistedChunks(String docId, VectorTarget target);

    /**
     * 删除指定文档的所有分片
     */
    void deleteByDocId(String docId);
}
