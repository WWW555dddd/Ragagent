package org.example.testrag.qa.service.impl;

import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.config.RagQaProperties;
import org.example.testrag.config.RagMemoryProperties;
import org.example.testrag.core.prompt.AgentPromptResolver;
import org.example.testrag.core.rewrite.QueryRewriteResult;
import org.example.testrag.core.rewrite.QueryRewriteService;
import org.example.testrag.core.rewrite.QueryRewriteSource;
import org.example.testrag.intent.core.IntentNode;
import org.example.testrag.intent.enums.IntentKind;
import org.example.testrag.intent.enums.IntentLevel;
import org.example.testrag.intent.runtime.IntentRecognitionResult;
import org.example.testrag.intent.runtime.IntentRecognitionService;
import org.example.testrag.intent.runtime.SelectedIntent;
import org.example.testrag.qa.controller.request.QaAskRequest;
import org.example.testrag.qa.controller.vo.QaAnswerVO;
import org.example.testrag.qa.core.RagPromptBuilder;
import org.example.testrag.qa.memory.ConversationMemoryService;
import org.example.testrag.qa.service.QaConversationService;
import org.example.testrag.rag.core.retrieval.HybridRetrievalService;
import org.example.testrag.rag.core.retrieval.fusion.RrfFusionService;
import org.example.testrag.rag.infra.chat.LLMService;
import org.example.testrag.rag.infra.mcp.McpIntentExecutionService;
import org.example.testrag.rag.infra.rerank.RerankedChunk;
import org.example.testrag.rag.infra.rerank.RerankerService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BasicQaServiceImplTest {

    @Test
    void shouldRecognizeIntentRouteKbAndUseConversationMemory() {
        RagQaProperties properties = new RagQaProperties();
        HybridRetrievalService hybridRetrieval = mock(HybridRetrievalService.class);
        RerankerService reranker = mock(RerankerService.class);
        LLMService llmService = mock(LLMService.class);
        QueryRewriteService rewriteService = mock(QueryRewriteService.class);
        IntentRecognitionService intentRecognition = mock(IntentRecognitionService.class);
        AgentPromptResolver promptResolver = mock(AgentPromptResolver.class);
        McpIntentExecutionService mcpService = mock(McpIntentExecutionService.class);
        ConversationMemoryService memory = mock(ConversationMemoryService.class);
        QaConversationService conversationService = mock(QaConversationService.class);

        RetrievedChunk chunk = RetrievedChunk.builder()
                .id("chunk-1")
                .text("员工每年享有十天年假。")
                .docId("doc-1")
                .docName("员工手册")
                .collectionName("kb_employee")
                .build();
        IntentNode intent = IntentNode.builder()
                .id("intent-leave")
                .name("年假政策咨询")
                .fullPath("人力资源 → 考勤管理 → 年假政策咨询")
                .level(IntentLevel.TOPIC)
                .kind(IntentKind.KB)
                .collectionNames(List.of("kb_employee"))
                .topK(5)
                .build();

        when(rewriteService.rewrite("年假几天")).thenReturn(new QueryRewriteResult(
                "年假几天", "年休假天数", List.of("年假 → 年休假"), QueryRewriteSource.DATABASE));
        when(intentRecognition.recognize("年休假天数")).thenReturn(new IntentRecognitionResult(
                List.of("年休假天数"),
                List.of(new SelectedIntent(intent, 0.94, List.of("年休假天数"))),
                List.of(), null, null));
        when(hybridRetrieval.retrieve(eq("年休假天数"), anyList(), eq(30), eq(30), eq(30)))
                .thenReturn(new HybridRetrievalService.RetrievalChannels(
                        List.of(chunk), List.of(chunk), List.of()));
        when(reranker.rerank(eq("年休假天数"), anyList(), eq(5)))
                .thenReturn(List.of(new RerankedChunk(chunk.toBuilder().score(0.9f).build(), 0.9)));
        when(promptResolver.resolveAll()).thenReturn(Map.of("KB_ANSWER", "你是知识库助手。"));
        when(memory.load("conversation-1", 8)).thenReturn(List.of(
                ChatMessage.user("上一轮问题"),
                ChatMessage.assistant("上一轮回答")));
        when(llmService.chat(any(ChatRequest.class))).thenReturn("员工每年享有十天年假。[资料1]");

        BasicQaServiceImpl service = new BasicQaServiceImpl(
                hybridRetrieval,
                new RrfFusionService(properties),
                reranker,
                new RagPromptBuilder(properties),
                llmService,
                properties,
                rewriteService,
                intentRecognition,
                promptResolver,
                mcpService,
                memory,
                conversationService,
                new RagMemoryProperties());

        QaAskRequest request = new QaAskRequest();
        request.setCollectionName("kb_employee");
        request.setQuestion("年假几天");
        request.setConversationId("conversation-1");

        QaAnswerVO result = service.ask(request);

        assertThat(result.getAnswer()).contains("十天年假");
        assertThat(result.getTrace().getRouteMode()).isEqualTo("KB");
        assertThat(result.getTrace().getSelectedIntentCodes()).containsExactly("intent-leave");
        assertThat(result.getTrace().getSubQuestions()).containsExactly("年休假天数");
        assertThat(result.getReferences()).hasSize(1);

        verify(hybridRetrieval).retrieve(
                "年休假天数", List.of("kb_employee"), 30, 30, 30);

        ArgumentCaptor<ChatRequest> chatCaptor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llmService).chat(chatCaptor.capture());
        assertThat(chatCaptor.getValue().getMessages())
                .extracting(ChatMessage::getContent)
                .anyMatch(content -> content.contains("上一轮问题"))
                .anyMatch(content -> content.contains("年休假天数"));
        verify(memory).append("conversation-1", "年假几天", "员工每年享有十天年假。[资料1]");
        verify(conversationService).recordTurn(
                "conversation-1",
                "年假几天",
                "员工每年享有十天年假。[资料1]",
                result.getReferences(),
                result.getTrace());
    }

    @Test
    void shouldSkipRetrievalForSystemOnlyIntent() {
        RagQaProperties properties = new RagQaProperties();
        HybridRetrievalService hybridRetrieval = mock(HybridRetrievalService.class);
        RerankerService reranker = mock(RerankerService.class);
        LLMService llmService = mock(LLMService.class);
        QueryRewriteService rewriteService = mock(QueryRewriteService.class);
        IntentRecognitionService intentRecognition = mock(IntentRecognitionService.class);
        AgentPromptResolver promptResolver = mock(AgentPromptResolver.class);
        McpIntentExecutionService mcpService = mock(McpIntentExecutionService.class);
        ConversationMemoryService memory = mock(ConversationMemoryService.class);
        QaConversationService conversationService = mock(QaConversationService.class);
        IntentNode intent = IntentNode.builder()
                .id("intent-identity")
                .name("助手身份介绍")
                .fullPath("企业知识 → 助手能力 → 助手身份介绍")
                .level(IntentLevel.TOPIC)
                .kind(IntentKind.SYSTEM)
                .promptTemplate("简洁介绍助手能力，不要编造功能。")
                .build();

        when(rewriteService.rewrite("你是谁")).thenReturn(new QueryRewriteResult(
                "你是谁", "你是谁", List.of(), QueryRewriteSource.QUERY_CACHE));
        when(intentRecognition.recognize("你是谁")).thenReturn(new IntentRecognitionResult(
                List.of("你是谁"),
                List.of(new SelectedIntent(intent, 0.98, List.of("你是谁"))),
                List.of(), null, null));
        when(promptResolver.resolveAll()).thenReturn(Map.of(
                "SYSTEM_CHAT", "你是企业知识助手。"));
        when(memory.load("conversation-system", 8)).thenReturn(List.of());
        when(llmService.chat(any(ChatRequest.class))).thenReturn("我是企业知识库问答助手。");

        BasicQaServiceImpl service = new BasicQaServiceImpl(
                hybridRetrieval,
                new RrfFusionService(properties), reranker,
                new RagPromptBuilder(properties), llmService, properties,
                rewriteService, intentRecognition, promptResolver,
                mcpService, memory, conversationService,
                new RagMemoryProperties());
        QaAskRequest request = new QaAskRequest();
        request.setCollectionName("main");
        request.setConversationId("conversation-system");
        request.setQuestion("你是谁");

        QaAnswerVO result = service.ask(request);

        assertThat(result.getTrace().getRouteMode()).isEqualTo("SYSTEM");
        assertThat(result.getReferences()).isEmpty();
        verifyNoInteractions(hybridRetrieval, reranker, mcpService);
    }
}
