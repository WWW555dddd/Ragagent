package org.example.testrag.rag.core.vector.decorator;

import org.example.testrag.core.chunk.model.Chunk;
import org.example.testrag.core.chunk.model.ChunkMetadata;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.rag.core.vector.VectorStoreService;
import org.example.testrag.rag.infra.graph.LightRagClient;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;

class GraphSyncingVectorStoreServiceTest {

    @Test
    void shouldWriteVectorsThenSyncWholeDocumentToGraph() {
        VectorStoreService delegate = mock(VectorStoreService.class);
        LightRagClient client = mock(LightRagClient.class);
        GraphSyncingVectorStoreService service =
                new GraphSyncingVectorStoreService(delegate, client);
        List<EmbeddedChunk> chunks = List.of(
                chunk("c1", "第一段"),
                chunk("c2", " "),
                chunk("c3", "第二段"));

        service.indexDocumentChunks("main", "doc-123", chunks);

        InOrder order = inOrder(delegate, client);
        order.verify(delegate).indexDocumentChunks("main", "doc-123", chunks);
        order.verify(client).upsertText("第一段\n\n第二段", "main_doc-123");
    }

    @Test
    void shouldKeepVectorWriteWhenGraphSyncFails() {
        VectorStoreService delegate = mock(VectorStoreService.class);
        LightRagClient client = mock(LightRagClient.class);
        doThrow(new IllegalStateException("graph down"))
                .when(client).upsertText("正文", "main_doc-123");
        GraphSyncingVectorStoreService service =
                new GraphSyncingVectorStoreService(delegate, client);

        assertThatCode(() -> service.indexDocumentChunks(
                "main", "doc-123", List.of(chunk("c1", "正文"))))
                .doesNotThrowAnyException();

        verify(delegate).indexDocumentChunks(
                eq("main"), eq("doc-123"), anyList());
    }

    @Test
    void shouldDeleteGraphAfterDocumentVectors() {
        VectorStoreService delegate = mock(VectorStoreService.class);
        LightRagClient client = mock(LightRagClient.class);
        GraphSyncingVectorStoreService service =
                new GraphSyncingVectorStoreService(delegate, client);

        service.deleteDocumentVectors("main", "doc-123");

        InOrder order = inOrder(delegate, client);
        order.verify(delegate).deleteDocumentVectors("main", "doc-123");
        order.verify(client).deleteByDoc("doc-123");
    }

    private EmbeddedChunk chunk(String id, String content) {
        return new EmbeddedChunk(
                new Chunk(id, 0, content,
                        content == null || content.isBlank() ? "empty-content" : content,
                        ChunkMetadata.empty()),
                new float[]{1.0f, 0.0f});
    }
}
