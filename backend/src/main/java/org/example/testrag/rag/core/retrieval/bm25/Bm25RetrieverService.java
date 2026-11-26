package org.example.testrag.rag.core.retrieval.bm25;

import org.example.testrag.common.convention.RetrievedChunk;

import java.util.List;

/**
 * 关键词检索接口。
 */
public interface Bm25RetrieverService {

    List<RetrievedChunk> retrieve(String query, List<String> collectionNames, int topK);
}
