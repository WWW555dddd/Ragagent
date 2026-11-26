package org.example.testrag.rag.core.graph;

import org.example.testrag.common.convention.RetrievedChunk;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 图谱关闭时的空实现，保证问答编排无需感知功能开关。
 */
@Service
@ConditionalOnProperty(prefix = "rag.graph", name = "type",
        havingValue = "none", matchIfMissing = true)
public class NoneKnowledgeGraphRetrieverService implements KnowledgeGraphRetrieverService {

    @Override
    public List<RetrievedChunk> retrieve(String query, List<String> collectionNames, int topK) {
        return List.of();
    }
}
