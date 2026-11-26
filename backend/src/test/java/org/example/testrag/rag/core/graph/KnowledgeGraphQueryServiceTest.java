package org.example.testrag.rag.core.graph;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.rag.controller.vo.KnowledgeGraphViewVO;
import org.example.testrag.rag.infra.graph.LightRagClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KnowledgeGraphQueryServiceTest {

    @Test
    void shouldFilterGraphByCollectionAndRemoveDanglingEdges() throws Exception {
        @SuppressWarnings("unchecked")
        ObjectProvider<LightRagClient> provider = mock(ObjectProvider.class);
        LightRagClient client = mock(LightRagClient.class);
        when(provider.getIfAvailable()).thenReturn(client);
        when(client.fetchGraph("预算", 2, 1000)).thenReturn(new ObjectMapper().readTree("""
                {
                  "nodes": [
                    {"id":"1","properties":{"entity_id":"项目预算","entity_type":"concept",
                      "file_path":"main_doc1","description":"预算总额<SEP>费用构成"}},
                    {"id":"2","properties":{"entity_id":"人工费","entity_type":"concept",
                      "file_path":"main_doc1","description":"人工费用"}},
                    {"id":"3","properties":{"entity_id":"其他库实体","entity_type":"concept",
                      "file_path":"product_doc2","description":"不应展示"}}
                  ],
                  "edges": [
                    {"id":"e1","source":"1","target":"2","type":"DIRECTED",
                      "properties":{"keywords":"包含<SEP>组成","description":"预算包含人工费"}},
                    {"id":"e2","source":"1","target":"3","type":"DIRECTED",
                      "properties":{"description":"跨库悬空边"}}
                  ],
                  "is_truncated":false
                }
                """));
        KnowledgeGraphQueryService service =
                new KnowledgeGraphQueryService(provider);

        KnowledgeGraphViewVO graph = service.getGraph(
                "预算", "main", null, 2, 80);

        assertThat(graph.getNodes()).extracting(KnowledgeGraphViewVO.Node::getName)
                .containsExactly("项目预算", "人工费");
        assertThat(graph.getNodes().getFirst().getDescription())
                .isEqualTo("预算总额\n费用构成");
        assertThat(graph.getEdges()).hasSize(1);
        assertThat(graph.getEdges().get(0).getLabel())
                .isEqualTo("包含 / 组成");
    }

    @Test
    void shouldDelegateEntitySearch() {
        @SuppressWarnings("unchecked")
        ObjectProvider<LightRagClient> provider = mock(ObjectProvider.class);
        LightRagClient client = mock(LightRagClient.class);
        when(provider.getIfAvailable()).thenReturn(client);
        when(client.fetchLabels("预算", 20)).thenReturn(List.of("项目预算", "费用预算"));

        KnowledgeGraphQueryService service =
                new KnowledgeGraphQueryService(provider);

        assertThat(service.searchEntities("预算", 20))
                .containsExactly("项目预算", "费用预算");
    }
}
