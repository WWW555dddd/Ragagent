package org.example.testrag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeChunkDO;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeChunkMapper;
import org.example.testrag.knowledge.dao.mapper.KnowledgeDocumentMapper;
import org.example.testrag.knowledge.service.KnowledgeGraphSyncService;
import org.example.testrag.rag.core.graph.GraphFileSource;
import org.example.testrag.rag.infra.graph.LightRagClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 使用关系库里的有效 Chunk 重建某个知识库的图谱文档。
 */
@Service
@RequiredArgsConstructor
public class KnowledgeGraphSyncServiceImpl implements KnowledgeGraphSyncService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final ObjectProvider<LightRagClient> lightRagClientProvider;

    @Override
    public GraphSyncResult syncKnowledgeBase(String kbId) {
        KnowledgeBaseDO knowledgeBase = knowledgeBaseMapper.selectById(kbId);
        if (knowledgeBase == null) {
            throw new ClientException("知识库不存在");
        }
        LightRagClient client = lightRagClientProvider.getIfAvailable();
        if (client == null) {
            throw new ClientException("知识图谱未启用，请配置 rag.graph.type=lightrag");
        }

        List<KnowledgeDocumentDO> documents = documentMapper.selectList(
                Wrappers.lambdaQuery(KnowledgeDocumentDO.class)
                        .eq(KnowledgeDocumentDO::getKbId, kbId)
                        .eq(KnowledgeDocumentDO::getEnabled, 1)
                        .orderByAsc(KnowledgeDocumentDO::getCreateTime));
        int documentCount = 0;
        int chunkCount = 0;
        int skipped = 0;
        for (KnowledgeDocumentDO document : documents) {
            List<KnowledgeChunkDO> chunks = chunkMapper.selectList(
                    Wrappers.lambdaQuery(KnowledgeChunkDO.class)
                            .eq(KnowledgeChunkDO::getDocId, document.getId())
                            .eq(KnowledgeChunkDO::getEnabled, 1)
                            .orderByAsc(KnowledgeChunkDO::getChunkIndex));
            String text = chunks.stream()
                    .map(KnowledgeChunkDO::getContent)
                    .filter(StringUtils::hasText)
                    .collect(Collectors.joining("\n\n"));
            if (!StringUtils.hasText(text)) {
                skipped++;
                continue;
            }
            client.upsertText(
                    text,
                    GraphFileSource.encode(knowledgeBase.getCollectionName(), document.getId()));
            documentCount++;
            chunkCount += chunks.size();
        }
        return new GraphSyncResult(documentCount, chunkCount, skipped);
    }
}
