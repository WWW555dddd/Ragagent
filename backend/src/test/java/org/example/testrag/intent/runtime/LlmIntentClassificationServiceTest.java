package org.example.testrag.intent.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.intent.core.IntentNode;
import org.example.testrag.intent.enums.IntentKind;
import org.example.testrag.intent.enums.IntentLevel;
import org.example.testrag.rag.infra.chat.LLMService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmIntentClassificationServiceTest {

    @Test
    void shouldValidateUnknownIdsDuplicatesAndScores() {
        LLMService llm = mock(LLMService.class);
        when(llm.chat(any(ChatRequest.class))).thenReturn("""
                ```json
                [
                  {"intentId":"a","score":0.72},
                  {"intentId":"unknown","score":1.0},
                  {"intentId":"a","score":0.88},
                  {"intentId":"b","score":1.5}
                ]
                ```
                """);
        LlmIntentClassificationService service = new LlmIntentClassificationService(
                llm, new ObjectMapper());

        List<IntentScore> scores = service.score("问题", List.of(candidate("a"), candidate("b")));

        assertThat(scores).containsExactly(new IntentScore("a", 0.88));
    }

    @Test
    void shouldRejectInvalidJson() {
        LLMService llm = mock(LLMService.class);
        when(llm.chat(any(ChatRequest.class))).thenReturn("not-json");
        LlmIntentClassificationService service = new LlmIntentClassificationService(
                llm, new ObjectMapper());

        assertThatThrownBy(() -> service.score("问题", List.of(candidate("a"))))
                .isInstanceOf(ServiceException.class);
    }

    private IntentCandidate candidate(String id) {
        IntentNode node = IntentNode.builder()
                .id(id)
                .name("意图" + id)
                .fullPath("领域 → 分类 → 意图" + id)
                .level(IntentLevel.TOPIC)
                .kind(IntentKind.KB)
                .build();
        return new IntentCandidate(node, node.getFullPath());
    }
}
