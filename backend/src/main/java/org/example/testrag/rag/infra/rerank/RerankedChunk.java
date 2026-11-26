package org.example.testrag.rag.infra.rerank;

import org.example.testrag.common.convention.RetrievedChunk;

/**
 * Cross-encoder 重排结果。
 */
public record RerankedChunk(RetrievedChunk chunk, double relevanceScore) {
}
