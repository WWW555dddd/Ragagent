package org.example.testrag.rag.infra.rerank;

import org.example.testrag.common.convention.RetrievedChunk;

import java.util.List;

/**
 * Cross-encoder 重排接口。
 */
public interface RerankerService {

    List<RerankedChunk> rerank(String query, List<RetrievedChunk> candidates, int topN);
}
