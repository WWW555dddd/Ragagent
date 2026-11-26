package org.example.testrag.rag.core.graph;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GraphFileSourceTest {

    @Test
    void shouldEncodeAndParseCollectionWithUnderscore() {
        String encoded = GraphFileSource.encode("kb_hr_main", "2125200055074447362");

        GraphFileSource parsed = GraphFileSource.parse("/documents/" + encoded);

        assertThat(parsed).isEqualTo(
                new GraphFileSource("kb_hr_main", "2125200055074447362"));
    }

    @Test
    void shouldRejectUnrecognizedPath() {
        assertThat(GraphFileSource.parse("plain-file-name")).isNull();
    }
}
