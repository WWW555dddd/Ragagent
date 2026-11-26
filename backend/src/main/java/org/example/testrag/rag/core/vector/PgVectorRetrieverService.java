package org.example.testrag.rag.core.vector;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.rag.core.retrieval.RetrieveRequest;
import org.example.testrag.rag.infra.embedding.EmbeddingService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.stream.Collectors;

/**
 * pgvector 向量检索实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "rag.vector.type", havingValue = "pg")
public class PgVectorRetrieverService implements VectorRetrieverService {

    private final JdbcTemplate jdbcTemplate;
    private final EmbeddingService embeddingService;

    @Override
    public List<RetrievedChunk> retrieve(RetrieveRequest request) {
        if (request == null || !StringUtils.hasText(request.getQuery())) {
            throw new ServiceException("向量检索问题不能为空");
        }
        return retrieveByVector(embedAndNormalize(request.getQuery()), request);
    }

    @Override
    public List<RetrievedChunk> retrieveByVector(float[] vector, RetrieveRequest request) {
        if (vector == null || vector.length == 0) {
            throw new ServiceException("查询向量不能为空");
        }
        List<String> collectionNames = request.getEffectiveCollectionNames();
        if (collectionNames.isEmpty()) {
            return List.of();
        }
        return queryByCollections(vector, collectionNames, Math.max(1, request.getTopK()));
    }

    @Override
    public float[] embedAndNormalize(String query) {
        List<Float> embedding = embeddingService.embed(query);
        if (embedding == null || embedding.isEmpty()) {
            throw new ServiceException("Embedding 服务返回空向量");
        }
        float[] vector = new float[embedding.size()];
        for (int i = 0; i < embedding.size(); i++) {
            vector[i] = embedding.get(i);
        }
        int expectedDimension = embeddingService.dimension();
        if (expectedDimension > 0 && vector.length != expectedDimension) {
            throw new ServiceException("查询向量维度不匹配：期望 " + expectedDimension
                    + "，实际 " + vector.length);
        }
        return normalize(vector);
    }

    @Override
    public boolean supportsGlobalRetrieval() {
        return true;
    }

    private List<RetrievedChunk> queryByCollections(float[] vector,
                                                    List<String> collectionNames,
                                                    int limit) {
        // 提升过滤检索的召回率；需要 pgvector >= 0.8。
        jdbcTemplate.execute("SET hnsw.ef_search = 200");
        try {
            jdbcTemplate.execute("SET hnsw.iterative_scan = relaxed_order");
        } catch (DataAccessException e) {
            // 低版本 pgvector 没有 iterative_scan，仍可执行基础 HNSW 检索。
            log.warn("当前 pgvector 不支持 hnsw.iterative_scan，过滤检索召回率可能下降: {}",
                    e.getMostSpecificCause().getMessage());
        }

        String vectorLiteral = toVectorLiteral(vector);
        String placeholders = collectionNames.stream()
                .map(ignored -> "?")
                .collect(Collectors.joining(", "));

        Object[] args = new Object[collectionNames.size() + 3];
        args[0] = vectorLiteral;
        for (int i = 0; i < collectionNames.size(); i++) {
            args[i + 1] = collectionNames.get(i);
        }
        args[collectionNames.size() + 1] = vectorLiteral;
        args[collectionNames.size() + 2] = limit;

        String sql = """
                SELECT v.id,
                       v.content,
                       v.collection_name,
                       v.metadata->>'doc_id' AS doc_id,
                       CASE WHEN v.metadata->>'chunk_index' ~ '^[0-9]+$'
                            THEN (v.metadata->>'chunk_index')::int END AS chunk_index,
                       d.doc_name,
                       1 - (v.embedding <=> ?::vector) AS score
                  FROM t_knowledge_vector v
                  LEFT JOIN t_knowledge_document d
                    ON d.id = v.metadata->>'doc_id'
                   AND d.deleted = 0
                 WHERE v.collection_name IN (%s)
                 ORDER BY v.embedding <=> ?::vector
                 LIMIT ?
                """.formatted(placeholders);

        return jdbcTemplate.query(sql, (rs, rowNum) -> RetrievedChunk.builder()
                .id(rs.getString("id"))
                .text(rs.getString("content"))
                .collectionName(rs.getString("collection_name"))
                .docId(rs.getString("doc_id"))
                .chunkIndex((Integer) rs.getObject("chunk_index"))
                .docName(rs.getString("doc_name"))
                .score(rs.getFloat("score"))
                .build(), args);
    }

    private float[] normalize(float[] vector) {
        double norm = 0;
        for (float value : vector) {
            norm += value * value;
        }
        norm = Math.sqrt(norm);
        if (norm == 0) {
            return vector;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
        return vector;
    }

    private String toVectorLiteral(float[] vector) {
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(vector[i]);
        }
        return builder.append(']').toString();
    }
}
