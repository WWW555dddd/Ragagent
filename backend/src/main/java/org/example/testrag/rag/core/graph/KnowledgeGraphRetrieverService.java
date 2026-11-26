package org.example.testrag.rag.core.graph;

import org.example.testrag.common.convention.RetrievedChunk;

import java.util.List;

/**
 * 知识图谱召回通道。
 */
public interface KnowledgeGraphRetrieverService {

    List<RetrievedChunk> retrieve(String query, List<String> collectionNames, int topK);
}
