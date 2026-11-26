package org.example.testrag.rag.core.retrieval.bm25;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.common.convention.exception.ServiceException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 从 pgvector 的原文列加载候选块，再在应用侧执行 BM25。
 * <p>
 * 这是基础问答链路的最小实现，不依赖额外搜索引擎；后续数据量增大时可替换为
 * Elasticsearch/OpenSearch 或 PostgreSQL BM25 扩展，问答编排接口无需变化。
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "rag.vector.type", havingValue = "pg")
public class PgBm25RetrieverService implements Bm25RetrieverService {

    private final JdbcTemplate jdbcTemplate;
    private final Bm25Ranker ranker;

    @Override
    public List<RetrievedChunk> retrieve(String query, List<String> collectionNames, int topK) {
        if (!StringUtils.hasText(query)) {
            throw new ServiceException("BM25 检索问题不能为空");
        }
        List<String> normalizedCollections = collectionNames == null ? List.of() : collectionNames.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .distinct()
                .toList();
        if (normalizedCollections.isEmpty()) {
            return List.of();
        }

        String placeholders = normalizedCollections.stream()
                .map(ignored -> "?")
                .collect(Collectors.joining(", "));
        String sql = """
                SELECT v.id,
                       v.content,
                       v.collection_name,
                       v.metadata->>'doc_id' AS doc_id,
                       CASE WHEN v.metadata->>'chunk_index' ~ '^[0-9]+$'
                            THEN (v.metadata->>'chunk_index')::int END AS chunk_index,
                       d.doc_name
                  FROM t_knowledge_vector v
                  LEFT JOIN t_knowledge_document d
                    ON d.id = v.metadata->>'doc_id'
                   AND d.deleted = 0
                 WHERE v.collection_name IN (%s)
                   AND v.content IS NOT NULL
                """.formatted(placeholders);

        List<RetrievedChunk> documents = jdbcTemplate.query(sql, (rs, rowNum) -> RetrievedChunk.builder()
                .id(rs.getString("id"))
                .text(rs.getString("content"))
                .collectionName(rs.getString("collection_name"))
                .docId(rs.getString("doc_id"))
                .chunkIndex((Integer) rs.getObject("chunk_index"))
                .docName(rs.getString("doc_name"))
                .build(), normalizedCollections.toArray());

        return ranker.rank(query, documents, Math.max(1, topK));
    }
}
