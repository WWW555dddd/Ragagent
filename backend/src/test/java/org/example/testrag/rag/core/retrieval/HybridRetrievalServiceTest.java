package org.example.testrag.rag.core.retrieval;

import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.rag.core.graph.KnowledgeGraphRetrieverService;
import org.example.testrag.rag.core.retrieval.bm25.Bm25RetrieverService;
import org.example.testrag.rag.core.vector.VectorRetrieverService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HybridRetrievalServiceTest {

    @Test
    void shouldReturnAllThreeChannelsWhenGraphFails() {
        VectorRetrieverService vector = mock(VectorRetrieverService.class);
        Bm25RetrieverService bm25 = mock(Bm25RetrieverService.class);
        KnowledgeGraphRetrieverService graph =
                mock(KnowledgeGraphRetrieverService.class);
        RetrievedChunk vectorChunk = RetrievedChunk.builder().id("v").text("V").build();
        RetrievedChunk bm25Chunk = RetrievedChunk.builder().id("b").text("B").build();
        when(vector.retrieve(any())).thenReturn(List.of(vectorChunk));
        when(bm25.retrieve("问题", List.of("main"), 30)).thenReturn(List.of(bm25Chunk));
        when(graph.retrieve("问题", List.of("main"), 30))
                .thenThrow(new IllegalStateException("graph down"));
        HybridRetrievalService service = new HybridRetrievalService(
                vector, bm25, graph, Runnable::run);

        HybridRetrievalService.RetrievalChannels result =
                service.retrieve("问题", List.of("main"), 30, 30, 30);

        assertThat(result.vectorHits()).containsExactly(vectorChunk);
        assertThat(result.bm25Hits()).containsExactly(bm25Chunk);
        assertThat(result.graphHits()).isEmpty();
    }
}
