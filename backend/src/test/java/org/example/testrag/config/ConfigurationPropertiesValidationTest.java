package org.example.testrag.config;

import org.example.testrag.core.parser.mineru.MinerUProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfigurationPropertiesValidationTest {

    @Test
    void shouldRejectInvalidQaTopKAndRrfK() {
        RagQaProperties properties = new RagQaProperties();
        properties.setRrfK(0);

        assertThatThrownBy(properties::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("rrf-k");
    }

    @Test
    void shouldRejectMinerULeaseShorterThanTimeout() {
        MinerUProperties properties = new MinerUProperties();
        properties.setTimeoutSeconds(600);
        properties.setLeaseSeconds(300);

        assertThatThrownBy(properties::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("lease-seconds");
    }

    @Test
    void shouldRejectUnregisteredDefaultEmbeddingModel() {
        AiEmbeddingProperties properties = new AiEmbeddingProperties();
        properties.setDefaultModel("missing");
        AiEmbeddingProperties.Candidate candidate = new AiEmbeddingProperties.Candidate();
        candidate.setId("registered");
        candidate.setProvider("siliconflow");
        candidate.setModel("model");
        candidate.setDimension(1536);
        properties.setCandidates(List.of(candidate));

        assertThatThrownBy(properties::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未在 candidates 中登记");
    }

    @Test
    void shouldRejectUnknownGraphType() {
        GraphProperties properties = new GraphProperties();
        properties.setType("neo4j-direct");

        assertThatThrownBy(properties::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("rag.graph.type");
    }

    @Test
    void shouldAcceptDefaultConfigurationValues() {
        assertThatCode(() -> new RagQaProperties().afterPropertiesSet())
                .doesNotThrowAnyException();
        assertThatCode(() -> new MinerUProperties().afterPropertiesSet())
                .doesNotThrowAnyException();
        assertThatCode(() -> new AiChatProperties().afterPropertiesSet())
                .doesNotThrowAnyException();
        assertThatCode(() -> new AiRerankProperties().afterPropertiesSet())
                .doesNotThrowAnyException();
        assertThatCode(() -> new GraphProperties().afterPropertiesSet())
                .doesNotThrowAnyException();
    }
}
