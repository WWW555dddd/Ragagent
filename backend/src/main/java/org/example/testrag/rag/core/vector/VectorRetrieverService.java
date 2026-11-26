package org.example.testrag.rag.core.vector;

import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.rag.core.retrieval.RetrieveRequest;

import java.util.List;

/**
 * 向量检索读侧接口。
 */
public interface VectorRetrieverService {

    default List<RetrievedChunk> retrieve(String query, int topK) {
        return retrieve(RetrieveRequest.builder()
                .query(query)
                .topK(topK)
                .build());
    }

    List<RetrievedChunk> retrieve(RetrieveRequest request);

    List<RetrievedChunk> retrieveByVector(float[] vector, RetrieveRequest request);

    float[] embedAndNormalize(String query);

    default boolean supportsGlobalRetrieval() {
        return false;
    }
}
