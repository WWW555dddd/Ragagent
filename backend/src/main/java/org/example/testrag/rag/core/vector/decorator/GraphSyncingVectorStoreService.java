package org.example.testrag.rag.core.vector.decorator;

import lombok.extern.slf4j.Slf4j;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.rag.core.graph.GraphFileSource;
import org.example.testrag.rag.core.vector.VectorStoreService;
import org.example.testrag.rag.infra.graph.LightRagClient;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 向量写入成功后的知识图谱同步装饰器。
 *
 * <p>图谱构建是文档级任务：按 chunk 顺序用空行拼回全文，再整体提交给 LightRAG。
 * 同步失败只告警，不阻断已经成功的向量写入。</p>
 */
@Slf4j
public class GraphSyncingVectorStoreService implements VectorStoreService {

    private final VectorStoreService delegate;
    private final LightRagClient lightRagClient;

    public GraphSyncingVectorStoreService(VectorStoreService delegate,
                                          LightRagClient lightRagClient) {
        this.delegate = delegate;
        this.lightRagClient = lightRagClient;
    }

    @Override
    public void indexDocumentChunks(String collectionName,
                                    String docId,
                                    List<EmbeddedChunk> chunks) {
        delegate.indexDocumentChunks(collectionName, docId, chunks);
        syncGraph(docId,
                () -> lightRagClient.upsertText(
                        concatDocument(chunks),
                        GraphFileSource.encode(collectionName, docId)));
    }

    @Override
    public void updateChunk(String collectionName, String docId, EmbeddedChunk chunk) {
        // 单块更新无法还原完整文档图，文档级重建会统一刷新图谱。
        delegate.updateChunk(collectionName, docId, chunk);
    }

    @Override
    public void deleteDocumentVectors(String collectionName, String docId) {
        delegate.deleteDocumentVectors(collectionName, docId);
        syncGraph(docId, () -> lightRagClient.deleteByDoc(docId));
    }

    @Override
    public void deleteChunkById(String collectionName, String chunkId) {
        delegate.deleteChunkById(collectionName, chunkId);
    }

    @Override
    public void deleteChunksByIds(String collectionName, List<String> chunkIds) {
        delegate.deleteChunksByIds(collectionName, chunkIds);
    }

    private String concatDocument(List<EmbeddedChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return "";
        }
        return chunks.stream()
                .map(EmbeddedChunk::content)
                .filter(content -> content != null && !content.isBlank())
                .collect(Collectors.joining("\n\n"));
    }

    private void syncGraph(String docId, Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            log.warn("知识图谱同步失败，向量已保留，docId={}", docId, e);
        }
    }
}
