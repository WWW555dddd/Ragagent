package org.example.testrag.qa.core;

import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.config.RagQaProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RagPromptBuilderTest {

    @Test
    void shouldCombineSystemPromptReferencesAndQuestion() {
        RagQaProperties properties = new RagQaProperties();
        properties.setMaxChunkChars(100);
        properties.setMaxContextChars(500);
        RagPromptBuilder builder = new RagPromptBuilder(properties);

        RagPromptBuilder.BuiltPrompt prompt = builder.build(
                "年假有几天？",
                "你是员工制度助手。",
                List.of(RetrievedChunk.builder()
                        .id("c1")
                        .docName("员工手册")
                        .chunkIndex(2)
                        .text("员工每年享有十天年假。")
                        .build()));

        assertThat(prompt.systemPrompt()).contains("你是员工制度助手");
        assertThat(prompt.systemPrompt()).contains("仅依据参考资料");
        assertThat(prompt.userPrompt()).contains("员工手册");
        assertThat(prompt.userPrompt()).contains("十天年假");
        assertThat(prompt.userPrompt()).contains("年假有几天");
    }
}
