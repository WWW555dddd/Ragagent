package org.example.testrag.rag.core.graph;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.rag.controller.vo.KnowledgeGraphViewVO;
import org.example.testrag.rag.infra.graph.LightRagClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 知识图谱可视化查询服务，只依赖 LightRAG 归一化后的节点与关系。
 */
@Service
@RequiredArgsConstructor
public class KnowledgeGraphQueryService {

    private final ObjectProvider<LightRagClient> lightRagClientProvider;

    public KnowledgeGraphViewVO getGraph(String entity,
                                         String collection,
                                         String docId,
                                         int depth,
                                         int limit) {
        LightRagClient client = requireClient();
        int maxDepth = depth > 0 ? Math.min(depth, 4) : 2;
        int maxNodes = limit > 0 ? Math.min(limit, 500) : 200;
        String label = StringUtils.hasText(entity) ? entity.trim() : "*";

        String sourceToken = null;
        if (StringUtils.hasText(docId)) {
            sourceToken = docId.trim();
        } else if (StringUtils.hasText(collection)) {
            sourceToken = collection.trim() + "_";
        }
        int fetchNodes = sourceToken == null ? maxNodes : 1000;
        return mapGraph(
                client.fetchGraph(label, maxDepth, fetchNodes),
                sourceToken,
                maxNodes);
    }

    public List<String> searchEntities(String keyword, int limit) {
        return requireClient().fetchLabels(keyword, limit);
    }

    private LightRagClient requireClient() {
        LightRagClient client = lightRagClientProvider.getIfAvailable();
        if (client == null) {
            throw new ServiceException("知识图谱未启用，请配置 rag.graph.type=lightrag");
        }
        return client;
    }

    private KnowledgeGraphViewVO mapGraph(JsonNode root,
                                          String sourceToken,
                                          int limit) {
        if (root == null) {
            throw new ServiceException("LightRAG 图谱查询失败，请检查服务状态");
        }
        List<KnowledgeGraphViewVO.Node> nodes = new ArrayList<>();
        List<KnowledgeGraphViewVO.Edge> edges = new ArrayList<>();
        Set<String> keptIds = new HashSet<>();
        boolean truncated = root.path("is_truncated").asBoolean(false);

        JsonNode nodeArray = root.path("nodes");
        if (nodeArray.isArray()) {
            for (JsonNode node : nodeArray) {
                String id = node.path("id").asText("");
                if (!StringUtils.hasText(id)) {
                    continue;
                }
                JsonNode properties = node.path("properties");
                if (sourceToken != null
                        && !properties.path("file_path").asText("").contains(sourceToken)) {
                    continue;
                }
                if (nodes.size() >= limit) {
                    truncated = true;
                    break;
                }
                String name = properties.path("entity_id").asText("");
                if (!StringUtils.hasText(name)) {
                    JsonNode labels = node.path("labels");
                    if (labels.isArray() && !labels.isEmpty()) {
                        name = labels.get(0).asText("");
                    }
                }
                keptIds.add(id);
                nodes.add(KnowledgeGraphViewVO.Node.builder()
                        .id(id)
                        .name(StringUtils.hasText(name) ? name : id)
                        .type(properties.path("entity_type").asText(""))
                        .description(cleanMerged(
                                properties.path("description").asText(""), "\n"))
                        .build());
            }
        }

        JsonNode edgeArray = root.path("edges");
        if (edgeArray.isArray()) {
            for (JsonNode edge : edgeArray) {
                String source = edge.path("source").asText("");
                String target = edge.path("target").asText("");
                if (!keptIds.contains(source) || !keptIds.contains(target)) {
                    continue;
                }
                JsonNode properties = edge.path("properties");
                String label = cleanMerged(
                        properties.path("keywords").asText(""), " / ");
                if (!StringUtils.hasText(label)) {
                    label = edge.path("type").asText("");
                }
                edges.add(KnowledgeGraphViewVO.Edge.builder()
                        .id(edge.path("id").asText(source + "-" + target))
                        .source(source)
                        .target(target)
                        .label(label)
                        .description(cleanMerged(
                                properties.path("description").asText(""), "\n"))
                        .build());
            }
        }
        return KnowledgeGraphViewVO.builder()
                .nodes(nodes)
                .edges(edges)
                .truncated(truncated)
                .build();
    }

    private String cleanMerged(String raw, String joiner) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        List<String> values = new ArrayList<>();
        for (String part : raw.split("<SEP>")) {
            String value = part.trim();
            if (StringUtils.hasText(value) && !values.contains(value)) {
                values.add(value);
            }
        }
        return String.join(joiner, values);
    }
}
