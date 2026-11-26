package org.example.testrag.qa.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.core.prompt.AgentPromptResolver;
import org.example.testrag.qa.controller.vo.QaConversationDetailVO;
import org.example.testrag.qa.controller.vo.QaMessageVO;
import org.example.testrag.qa.service.QaConversationService;
import org.example.testrag.rag.infra.chat.LLMService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QaRecommendationServiceImplTest {

    @Test
    void shouldGenerateRecommendationsUsingRecommendedQuestionsSlot() {
        QaConversationService conversationService = mock(QaConversationService.class);
        AgentPromptResolver promptResolver = mock(AgentPromptResolver.class);
        LLMService llm = mock(LLMService.class);
        when(conversationService.detailByConversationKey("key")).thenReturn(
                QaConversationDetailVO.builder()
                        .messages(List.of(
                                QaMessageVO.builder().role("USER").content("预算是多少？").build(),
                                QaMessageVO.builder().role("ASSISTANT").content("预算为45.13万元。").build()))
                        .build());
        when(promptResolver.resolveAll()).thenReturn(Map.of(
                "RECOMMENDED_QUESTIONS",
                "问题={question};回答={answer};资料={chunks};生成{count}个"));
        when(llm.chat(any(ChatRequest.class)))
                .thenReturn("[\"预算包含哪些费用？\",\"项目由谁承担经费？\"]");

        QaRecommendationServiceImpl service = new QaRecommendationServiceImpl(
                conversationService, promptResolver, llm, new ObjectMapper());
        List<String> result = service.generate("key", 2);

        assertThat(result).containsExactly("预算包含哪些费用？", "项目由谁承担经费？");
        verify(llm).chat(any(ChatRequest.class));
    }
}
