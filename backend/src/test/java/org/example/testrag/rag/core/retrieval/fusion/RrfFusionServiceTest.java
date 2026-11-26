package org.example.testrag.rag.core.retrieval.fusion;

import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.config.RagQaProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RrfFusionServiceTest {

    private final RrfFusionService fusionService = new RrfFusionService(new RagQaProperties());

    @Test
    void shouldBoostChunksThatAppearInBothChannels() {
        List<RetrievedChunk> vectorHits = List.of(
                chunk("a", "A"),
                chunk("b", "B"));
        List<RetrievedChunk> bm25Hits = List.of(
                chunk("c", "C"),
                chunk("a", "A"));

        List<RrfFusionService.FusedChunk> result = fusionService.fuse(vectorHits, bm25Hits, 30);

        assertThat(result).hasSize(3);
        assertThat(result.get(0).chunk().getId()).isEqualTo("a");
        assertThat(result.get(0).rrfScore()).isPositive();
        assertThat(result.get(0).vectorScore()).isNotNull();
        assertThat(result.get(0).bm25Score()).isNotNull();
        assertThat(result.get(0).graphScore()).isNull();
    }

    @Test
    void shouldFuseVectorBm25AndGraphChannels() {
        List<RetrievedChunk> vectorHits = List.of(chunk("a", "A"), chunk("b", "B"));
        List<RetrievedChunk> bm25Hits = List.of(chunk("b", "B"), chunk("c", "C"));
        List<RetrievedChunk> graphHits = List.of(chunk("graph:b", "B"), chunk("d", "D"));

        List<RrfFusionService.FusedChunk> result = fusionService.fuse(
                vectorHits, bm25Hits, graphHits, 30);

        assertThat(result).extracting(item -> item.chunk().getId())
                .contains("a", "b", "c", "graph:b", "d");
        assertThat(result)
                .filteredOn(item -> "graph:b".equals(item.chunk().getId()))
                .singleElement()
                .satisfies(item -> assertThat(item.graphScore()).isNotNull());
    }

    private RetrievedChunk chunk(String id, String text) {
        return RetrievedChunk.builder().id(id).text(text).score(0.5f).build();
    }
}
