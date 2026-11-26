package org.example.testrag.rag.core.retrieval;

import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.rag.core.graph.KnowledgeGraphRetrieverService;
import org.example.testrag.rag.core.retrieval.bm25.Bm25RetrieverService;
import org.example.testrag.rag.core.vector.VectorRetrieverService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * 三路召回扇出：向量、BM25、知识图谱并行执行。
 */
@Service
@Slf4j
public class HybridRetrievalService {

    private final VectorRetrieverService vectorRetrieverService;
    private final Bm25RetrieverService bm25RetrieverService;
    private final KnowledgeGraphRetrieverService graphRetrieverService;
    private final Executor retrievalChannelExecutor;

    public HybridRetrievalService(VectorRetrieverService vectorRetrieverService,
                                  Bm25RetrieverService bm25RetrieverService,
                                  KnowledgeGraphRetrieverService graphRetrieverService,
                                  @Qualifier("retrievalChannelExecutor")
                                  Executor retrievalChannelExecutor) {
        this.vectorRetrieverService = vectorRetrieverService;
        this.bm25RetrieverService = bm25RetrieverService;
        this.graphRetrieverService = graphRetrieverService;
        this.retrievalChannelExecutor = retrievalChannelExecutor;
    }

    public RetrievalChannels retrieve(String question,
                                      List<String> collectionNames,
                                      int vectorTopK,
                                      int bm25TopK,
                                      int graphTopK) {
        CompletableFuture<List<RetrievedChunk>> vectorFuture = CompletableFuture.supplyAsync(
                () -> vectorRetrieverService.retrieve(RetrieveRequest.builder()
                        .query(question)
                        .collectionNames(collectionNames)
                        .topK(vectorTopK)
                        .build()),
                retrievalChannelExecutor);
        CompletableFuture<List<RetrievedChunk>> bm25Future = CompletableFuture.supplyAsync(
                () -> bm25RetrieverService.retrieve(question, collectionNames, bm25TopK),
                retrievalChannelExecutor);
        CompletableFuture<List<RetrievedChunk>> graphFuture = CompletableFuture.supplyAsync(
                        () -> graphRetrieverService.retrieve(question, collectionNames, graphTopK),
                        retrievalChannelExecutor)
                .exceptionally(error -> {
                    log.warn("知识图谱召回失败，主链路继续使用向量与 BM25: {}",
                            error.getMessage());
                    return List.of();
                });

        try {
            return new RetrievalChannels(
                    safeList(vectorFuture.join()),
                    safeList(bm25Future.join()),
                    safeList(graphFuture.join()));
        } catch (CompletionException e) {
            vectorFuture.cancel(true);
            bm25Future.cancel(true);
            graphFuture.cancel(true);
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw e;
        }
    }

    private List<RetrievedChunk> safeList(List<RetrievedChunk> chunks) {
        return chunks == null ? List.of() : List.copyOf(chunks);
    }

    public record RetrievalChannels(List<RetrievedChunk> vectorHits,
                                    List<RetrievedChunk> bm25Hits,
                                    List<RetrievedChunk> graphHits) {
    }
}
