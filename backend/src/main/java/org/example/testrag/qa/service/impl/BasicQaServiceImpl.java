package org.example.testrag.qa.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.common.convention.RetrievedChunk;
import org.example.testrag.common.convention.RetrievedChunkKey;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.config.RagQaProperties;
import org.example.testrag.config.RagMemoryProperties;
import org.example.testrag.core.prompt.AgentPromptResolver;
import org.example.testrag.core.prompt.AgentPromptSlot;
import org.example.testrag.core.rewrite.QueryRewriteResult;
import org.example.testrag.core.rewrite.QueryRewriteService;
import org.example.testrag.intent.core.IntentNode;
import org.example.testrag.intent.enums.IntentKind;
import org.example.testrag.intent.runtime.IntentRecognitionResult;
import org.example.testrag.intent.runtime.IntentRecognitionService;
import org.example.testrag.intent.runtime.SelectedIntent;
import org.example.testrag.qa.controller.request.QaAskRequest;
import org.example.testrag.qa.controller.vo.QaAnswerVO;
import org.example.testrag.qa.controller.vo.QaReferenceVO;
import org.example.testrag.qa.controller.vo.QaTraceVO;
import org.example.testrag.qa.core.RagPromptBuilder;
import org.example.testrag.qa.memory.ConversationMemoryService;
import org.example.testrag.qa.service.QaConversationService;
import org.example.testrag.qa.service.QaService;
import org.example.testrag.rag.core.retrieval.HybridRetrievalService;
import org.example.testrag.rag.core.retrieval.fusion.RrfFusionService;
import org.example.testrag.rag.infra.chat.LLMService;
import org.example.testrag.rag.infra.mcp.McpIntentExecutionService;
import org.example.testrag.rag.infra.mcp.McpToolCallResult;
import org.example.testrag.rag.infra.rerank.RerankedChunk;
import org.example.testrag.rag.infra.rerank.RerankerService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 意图识别 + 确定性路由的问答主链路。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BasicQaServiceImpl implements QaService {

    private final HybridRetrievalService hybridRetrievalService;
    private final RrfFusionService rrfFusionService;
    private final RerankerService rerankerService;
    private final RagPromptBuilder promptBuilder;
    private final LLMService llmService;
    private final RagQaProperties properties;
    private final QueryRewriteService queryRewriteService;
    private final IntentRecognitionService intentRecognitionService;
    private final AgentPromptResolver agentPromptResolver;
    private final McpIntentExecutionService mcpIntentExecutionService;
    private final ConversationMemoryService conversationMemoryService;
    private final QaConversationService conversationService;
    private final RagMemoryProperties memoryProperties;

    @Override
    public QaAnswerVO ask(QaAskRequest request) {
        long startNanos = System.nanoTime();
        ValidatedQuestion validated = validate(request);
        QueryRewriteResult rewrite = queryRewriteService.rewrite(validated.question());
        String retrievalQuestion = rewrite.rewrittenQuestion();
        IntentRecognitionResult recognition = intentRecognitionService.recognize(retrievalQuestion);

        if (recognition.needsClarification()) {
            String answer = recognition.clarificationQuestion();
            return answerResult(validated,
                    answer, List.of(),
                    trace(0, 0, 0, 0, 0, startNanos, rewrite, recognition, "CLARIFY"));
        }

        List<SelectedIntent> selected = recognition.selectedIntents();
        List<ChatMessage> history = conversationMemoryService.load(
                validated.conversationId(), memoryProperties.getRecentMessageLimit());

        if (selected.isEmpty()) {
            KnowledgeAggregate knowledge = retrieveKnowledge(
                    retrievalQuestion,
                    List.of(validated.collectionName()),
                    properties.getRerankTopK());
            String answer = generateAnswer(
                    validated, retrievalQuestion, List.of(), knowledge,
                    List.of(), history);
            return answerResult(validated,
                    answer, toReferences(knowledge.chunks()),
                    trace(knowledge.vectorHits(), knowledge.bm25Hits(), knowledge.graphHits(),
                            knowledge.rrfCandidates(), knowledge.chunks().size(),
                            startNanos, rewrite, recognition, "FALLBACK"));
        }

        Set<IntentKind> kinds = selected.stream()
                .map(item -> item.intent().getKind())
                .collect(Collectors.toSet());
        String routeMode = routeMode(kinds);
        KnowledgeAggregate knowledge = new KnowledgeAggregate(
                List.of(), 0, 0, 0, 0);
        for (SelectedIntent item : selected) {
            if (item.intent().getKind() != IntentKind.KB) {
                continue;
            }
            List<String> collections = item.intent().getEffectiveCollectionNames();
            if (collections.isEmpty()) {
                log.warn("KB 意图未绑定 Collection，已跳过：{}", item.intent().getId());
                continue;
            }
            int topK = item.intent().getTopK() == null
                    ? properties.getRerankTopK() : item.intent().getTopK();
            String question = item.subQuestions().isEmpty()
                    ? retrievalQuestion : String.join("；", item.subQuestions());
            knowledge = knowledge.merge(retrieveKnowledge(question, collections, topK));
        }

        List<String> supplementaryContexts = new ArrayList<>();
        for (SelectedIntent item : selected) {
            if (item.intent().getKind() != IntentKind.MCP) {
                continue;
            }
            McpToolCallResult mcp = mcpIntentExecutionService.execute(item);
            if (mcp.needsClarification()) {
                return answerResult(validated,
                        mcp.error(), List.of(),
                        trace(knowledge.vectorHits(), knowledge.bm25Hits(), knowledge.graphHits(),
                                knowledge.rrfCandidates(), knowledge.chunks().size(),
                                startNanos, rewrite, recognition, routeMode));
            }
            if (mcp.success()) {
                supplementaryContexts.add("MCP 工具 " + mcp.toolId()
                        + " 执行结果：\n" + mcp.content());
            } else {
                supplementaryContexts.add("MCP 工具 " + mcp.toolId()
                        + " 未能执行：" + mcp.error());
            }
        }

        String answer = generateAnswer(
                validated, retrievalQuestion, selected, knowledge,
                supplementaryContexts, history);
        return answerResult(validated,
                answer, toReferences(knowledge.chunks()),
                trace(knowledge.vectorHits(), knowledge.bm25Hits(), knowledge.graphHits(),
                        knowledge.rrfCandidates(), knowledge.chunks().size(),
                        startNanos, rewrite, recognition, routeMode));
    }

    private KnowledgeAggregate retrieveKnowledge(String question,
                                                 List<String> collections,
                                                 int topK) {
        if (collections == null || collections.isEmpty()) {
            return new KnowledgeAggregate(List.of(), 0, 0, 0, 0);
        }
        List<String> normalized = collections.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
        if (normalized.isEmpty()) {
            return new KnowledgeAggregate(List.of(), 0, 0, 0, 0);
        }
        HybridRetrievalService.RetrievalChannels channels = hybridRetrievalService.retrieve(
                question,
                normalized,
                properties.getVectorTopK(),
                properties.getBm25TopK(),
                properties.getGraphTopK());
        List<RrfFusionService.FusedChunk> fused = rrfFusionService.fuse(
                channels.vectorHits(),
                channels.bm25Hits(),
                channels.graphHits(),
                properties.getRrfTopK());
        List<RerankedChunk> reranked = fused.isEmpty()
                ? List.of()
                : rerankerService.rerank(
                        question,
                        fused.stream().map(RrfFusionService.FusedChunk::chunk).toList(),
                        topK);
        return new KnowledgeAggregate(
                reranked,
                channels.vectorHits().size(),
                channels.bm25Hits().size(),
                channels.graphHits().size(),
                fused.size());
    }

    private String generateAnswer(ValidatedQuestion validated,
                                  String retrievalQuestion,
                                  List<SelectedIntent> selected,
                                  KnowledgeAggregate knowledge,
                                  List<String> supplementaryContexts,
                                  List<ChatMessage> history) {
        boolean hasKb = selected.stream().anyMatch(item -> item.intent().getKind() == IntentKind.KB);
        boolean hasMcp = selected.stream().anyMatch(item -> item.intent().getKind() == IntentKind.MCP);
        boolean hasSystem = selected.stream().anyMatch(item -> item.intent().getKind() == IntentKind.SYSTEM);

        if (knowledge.chunks().isEmpty() && supplementaryContexts.isEmpty()
                && (selected.isEmpty() || !hasSystem)) {
            return selected.isEmpty()
                    ? "根据现有资料无法确定。未在当前知识库中检索到相关内容。"
                    : "根据现有资料无法确定。已命中相关意图，但没有检索到可用内容。";
        }

        boolean fallbackKnowledge = selected.isEmpty() && !knowledge.chunks().isEmpty();
        String agentPrompt = resolveAgentPrompt(
                validated.systemPrompt(), hasKb || fallbackKnowledge, hasMcp, hasSystem);
        String systemPrompt = appendIntentInstructions(agentPrompt, selected);
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(systemPrompt));
        messages.addAll(history);

        if (knowledge.chunks().isEmpty() && supplementaryContexts.isEmpty()) {
            messages.add(ChatMessage.user(retrievalQuestion));
        } else {
            RagPromptBuilder.BuiltPrompt prompt = promptBuilder.build(
                    retrievalQuestion, systemPrompt,
                    knowledge.chunks().stream()
                            .map(RerankedChunk::chunk)
                            .toList(),
                    supplementaryContexts);
            messages.set(0, ChatMessage.system(prompt.systemPrompt()));
            messages.add(ChatMessage.user(prompt.userPrompt()));
        }
        return llmService.chat(ChatRequest.builder().messages(messages).build());
    }

    private String resolveAgentPrompt(String requestedSystemPrompt,
                                      boolean hasKb,
                                      boolean hasMcp,
                                      boolean hasSystem) {
        if (StringUtils.hasText(requestedSystemPrompt)) {
            return requestedSystemPrompt.strip();
        }
        AgentPromptSlot slot;
        if (hasKb && hasMcp) {
            slot = AgentPromptSlot.MIXED_ANSWER;
        } else if (hasMcp) {
            slot = AgentPromptSlot.MCP_ANSWER;
        } else if (hasKb) {
            slot = AgentPromptSlot.KB_ANSWER;
        } else {
            slot = AgentPromptSlot.SYSTEM_CHAT;
        }
        try {
            return agentPromptResolver.resolveAll().getOrDefault(slot.name(), "");
        } catch (Exception e) {
            log.warn("读取激活智能体提示词失败，使用基础提示词", e);
            return "";
        }
    }

    private String appendIntentInstructions(String basePrompt, List<SelectedIntent> selected) {
        StringBuilder builder = new StringBuilder(
                basePrompt == null ? "" : basePrompt.strip());
        List<String> instructions = new ArrayList<>();
        for (SelectedIntent item : selected) {
            IntentNode node = item.intent();
            if (StringUtils.hasText(node.getPromptSnippet())) {
                instructions.add(node.getPromptSnippet().strip());
            }
            if (StringUtils.hasText(node.getPromptTemplate())) {
                instructions.add(node.getPromptTemplate().strip());
            }
        }
        List<String> distinct = instructions.stream().distinct().toList();
        if (!distinct.isEmpty()) {
            builder.append("\n\n当前命中意图的场景规则：\n");
            for (int i = 0; i < distinct.size(); i++) {
                builder.append(i + 1).append(". ").append(distinct.get(i)).append('\n');
            }
        }
        return builder.toString();
    }

    private String routeMode(Set<IntentKind> kinds) {
        if (kinds.size() > 1) {
            return "MIXED_" + kinds.stream()
                    .map(IntentKind::name)
                    .sorted()
                    .collect(Collectors.joining("_"));
        }
        return kinds.isEmpty() ? "FALLBACK" : kinds.iterator().next().name();
    }

    private QaAnswerVO answerResult(ValidatedQuestion validated,
                                    String answer,
                                    List<QaReferenceVO> references,
                                    QaTraceVO trace) {
        conversationService.recordTurn(
                validated.conversationId(),
                validated.question(),
                answer,
                references,
                trace);
        conversationMemoryService.append(
                validated.conversationId(), validated.question(), answer);
        return QaAnswerVO.builder()
                .answer(answer)
                .references(references)
                .trace(trace)
                .build();
    }

    private List<QaReferenceVO> toReferences(List<RerankedChunk> reranked) {
        return reranked.stream().map(this::toReference).toList();
    }

    private QaReferenceVO toReference(RerankedChunk item) {
        RetrievedChunk chunk = item.chunk();
        return QaReferenceVO.builder()
                .chunkId(chunk.getId())
                .docId(chunk.getDocId())
                .docName(chunk.getDocName())
                .chunkIndex(chunk.getChunkIndex())
                .collectionName(chunk.getCollectionName())
                .content(chunk.getText())
                .rerankScore(item.relevanceScore())
                .build();
    }

    private QaTraceVO trace(int vectorHits,
                            int bm25Hits,
                            int graphHits,
                            int rrfCandidates,
                            int rerankHits,
                            long startNanos,
                            QueryRewriteResult rewrite,
                            IntentRecognitionResult recognition,
                            String routeMode) {
        return QaTraceVO.builder()
                .vectorHits(vectorHits)
                .bm25Hits(bm25Hits)
                .graphHits(graphHits)
                .rrfCandidates(rrfCandidates)
                .rerankHits(rerankHits)
                .elapsedMs((System.nanoTime() - startNanos) / 1_000_000)
                .originalQuestion(rewrite.originalQuestion())
                .rewrittenQuestion(rewrite.rewrittenQuestion())
                .keywordMappingSource(rewrite.source().name())
                .keywordMappingsApplied(rewrite.appliedMappings().size())
                .subQuestions(recognition.subQuestions())
                .selectedIntentCodes(recognition.selectedIntents().stream()
                        .map(item -> item.intent().getId()).toList())
                .selectedIntentPaths(recognition.selectedIntents().stream()
                        .map(item -> item.intent().getFullPath()).toList())
                .selectedIntentKinds(recognition.selectedIntents().stream()
                        .map(item -> item.intent().getKind().name()).toList())
                .failedSubQuestions(recognition.failedSubQuestions())
                .routeMode(routeMode)
                .fallbackReason(recognition.fallbackReason())
                .clarificationQuestion(recognition.clarificationQuestion())
                .build();
    }

    private ValidatedQuestion validate(QaAskRequest request) {
        if (request == null) {
            throw new ClientException("问答请求不能为空");
        }
        String collectionName = StringUtils.trimWhitespace(request.getCollectionName());
        if (!StringUtils.hasText(collectionName)) {
            throw new ClientException("collectionName 不能为空");
        }
        if (collectionName.length() > 64) {
            throw new ClientException("collectionName 长度不能超过 64");
        }
        String question = StringUtils.trimWhitespace(request.getQuestion());
        if (!StringUtils.hasText(question)) {
            throw new ClientException("question 不能为空");
        }
        if (question.length() > properties.getMaxQuestionChars()) {
            throw new ClientException("question 长度不能超过 " + properties.getMaxQuestionChars());
        }
        String systemPrompt = StringUtils.trimWhitespace(request.getSystemPrompt());
        if (StringUtils.hasText(systemPrompt)
                && systemPrompt.length() > properties.getMaxSystemPromptChars()) {
            throw new ClientException("systemPrompt 长度不能超过 " + properties.getMaxSystemPromptChars());
        }
        String conversationId = StringUtils.trimWhitespace(request.getConversationId());
        if (StringUtils.hasText(conversationId) && conversationId.length() > 128) {
            throw new ClientException("conversationId 长度不能超过 128");
        }
        return new ValidatedQuestion(
                collectionName, question, systemPrompt, conversationId);
    }

    private record ValidatedQuestion(String collectionName,
                                     String question,
                                     String systemPrompt,
                                     String conversationId) {
    }

    private record KnowledgeAggregate(List<RerankedChunk> chunks,
                                      int vectorHits,
                                      int bm25Hits,
                                      int graphHits,
                                      int rrfCandidates) {

        private KnowledgeAggregate {
            chunks = chunks == null ? List.of() : List.copyOf(chunks);
        }

        private KnowledgeAggregate merge(KnowledgeAggregate other) {
            Map<String, RerankedChunk> merged = new LinkedHashMap<>();
            for (RerankedChunk item : chunks) merged.put(RetrievedChunkKey.of(item.chunk()), item);
            for (RerankedChunk item : other.chunks) {
                merged.merge(RetrievedChunkKey.of(item.chunk()), item,
                        (left, right) -> left.relevanceScore() >= right.relevanceScore()
                                ? left : right);
            }
            List<RerankedChunk> result = merged.values().stream()
                    .sorted(Comparator.comparingDouble(RerankedChunk::relevanceScore).reversed())
                    .toList();
            return new KnowledgeAggregate(
                    result,
                    vectorHits + other.vectorHits,
                    bm25Hits + other.bm25Hits,
                    graphHits + other.graphHits,
                    rrfCandidates + other.rrfCandidates);
        }
    }
}
