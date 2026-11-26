package org.example.testrag.rag.core.graph;

import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.rag.infra.graph.LightRagClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * LightRAG 图谱召回，并补齐文档真实标题。
 */
@Service
@ConditionalOnProperty(prefix = "rag.graph", name = "type", havingValue = "lightrag")
public class LightRagKnowledgeGraphRetrieverService implements KnowledgeGraphRetrieverService {

    private final LightRagClient client;
    private final JdbcTemplate jdbcTemplate;

    public LightRagKnowledgeGraphRetrieverService(LightRagClient client, JdbcTemplate jdbcTemplate) {
        this.client = client;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<RetrievedChunk> retrieve(String query, List<String> collectionNames, int topK) {
        List<RetrievedChunk> chunks = client.retrieve(query, collectionNames, topK);
        if (chunks.isEmpty()) {
            return chunks;
        }
        List<String> docIds = chunks.stream()
                .map(RetrievedChunk::getDocId)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (docIds.isEmpty()) {
            return chunks;
        }
        String placeholders = docIds.stream().map(ignored -> "?")
                .collect(Collectors.joining(", "));
        Map<String, String> docNames = new HashMap<>();
        jdbcTemplate.query(
                "SELECT id, doc_name FROM t_knowledge_document WHERE deleted = 0 AND id IN ("
                        + placeholders + ")",
                rs -> {
                    docNames.put(rs.getString("id"), rs.getString("doc_name"));
                },
                docIds.toArray());
        if (docNames.isEmpty()) {
            return chunks;
        }
        return chunks.stream()
                .map(chunk -> StringUtils.hasText(chunk.getDocId())
                        ? chunk.toBuilder().docName(docNames.get(chunk.getDocId())).build()
                        : chunk)
                .filter(Objects::nonNull)
                .toList();
    }
}
