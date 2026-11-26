package org.example.testrag.rag.core.retrieval.fusion;

import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.common.convention.RetrievedChunkKey;
import org.example.testrag.config.RagQaProperties;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal Rank Fusion：只依赖各通道名次，不要求向量分和 BM25 分处在同一量纲。
 */
@Component
public class RrfFusionService {

    private final RagQaProperties properties;

    public RrfFusionService(RagQaProperties properties) {
        this.properties = properties;
    }

    public List<FusedChunk> fuse(List<RetrievedChunk> vectorHits,
                                 List<RetrievedChunk> bm25Hits,
                                 int topK) {
        return fuse(vectorHits, bm25Hits, List.of(), topK);
    }

    public List<FusedChunk> fuse(List<RetrievedChunk> vectorHits,
                                 List<RetrievedChunk> bm25Hits,
                                 List<RetrievedChunk> graphHits,
                                 int topK) {
        Map<String, Accumulator> accumulators = new LinkedHashMap<>();
        addChannel(accumulators, vectorHits, properties.getVectorWeight(), Channel.VECTOR);
        addChannel(accumulators, bm25Hits, properties.getBm25Weight(), Channel.BM25);
        addChannel(accumulators, graphHits, properties.getGraphWeight(), Channel.GRAPH);

        return accumulators.values().stream()
                .filter(item -> item.rrfScore > 0)
                .sorted(Comparator.comparingDouble(Accumulator::rrfScore).reversed()
                        .thenComparing(Accumulator::key))
                .limit(Math.max(0, topK))
                .map(item -> new FusedChunk(
                        item.chunk,
                        item.rrfScore,
                        item.vectorScore,
                        item.bm25Score,
                        item.graphScore))
                .toList();
    }

    private void addChannel(Map<String, Accumulator> accumulators,
                            List<RetrievedChunk> hits,
                            double weight,
                            Channel channel) {
        if (weight <= 0 || hits == null || hits.isEmpty()) {
            return;
        }
        int rank = 0;
        for (RetrievedChunk hit : hits) {
            if (hit == null) {
                continue;
            }
            rank++;
            String key = RetrievedChunkKey.of(hit);
            Accumulator accumulator = accumulators.computeIfAbsent(
                    key, ignored -> new Accumulator(key, hit));
            accumulator.chunk = merge(accumulator.chunk, hit);
            accumulator.rrfScore += weight / (properties.getRrfK() + rank);
            switch (channel) {
                case VECTOR -> accumulator.vectorScore = hit.getScore();
                case BM25 -> accumulator.bm25Score = hit.getScore();
                case GRAPH -> accumulator.graphScore = hit.getScore();
            }
        }
    }

    private RetrievedChunk merge(RetrievedChunk target, RetrievedChunk source) {
        RetrievedChunk.RetrievedChunkBuilder builder = target.toBuilder();
        if (target.getText() == null) {
            builder.text(source.getText());
        }
        if (target.getCollectionName() == null) {
            builder.collectionName(source.getCollectionName());
        }
        if (target.getDocId() == null) {
            builder.docId(source.getDocId());
        }
        if (target.getChunkIndex() == null) {
            builder.chunkIndex(source.getChunkIndex());
        }
        if (target.getDocName() == null) {
            builder.docName(source.getDocName());
        }
        return builder.build();
    }

    public record FusedChunk(RetrievedChunk chunk,
                             double rrfScore,
                             Float vectorScore,
                             Float bm25Score,
                             Float graphScore) {
    }

    private enum Channel {
        VECTOR,
        BM25,
        GRAPH
    }

    private static final class Accumulator {
        private final String key;
        private RetrievedChunk chunk;
        private double rrfScore;
        private Float vectorScore;
        private Float bm25Score;
        private Float graphScore;

        private Accumulator(String key, RetrievedChunk chunk) {
            this.key = key;
            this.chunk = chunk;
        }

        private String key() {
            return key;
        }

        private double rrfScore() {
            return rrfScore;
        }
    }
}
