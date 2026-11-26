package org.example.testrag.intent.runtime;

import lombok.extern.slf4j.Slf4j;
import org.example.testrag.config.RagIntentProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 并行执行 LLM 打分，并由后端完成过滤、限额、去重和澄清判断。
 */
@Slf4j
@Service
public class IntentRecognitionService {

    private final IntentTreeRuntimeService treeRuntimeService;
    private final IntentClassificationService classificationService;
    private final IntentSubQuestionSplitter splitter;
    private final RagIntentProperties properties;
    private final Executor executor;

    public IntentRecognitionService(
            IntentTreeRuntimeService treeRuntimeService,
            IntentClassificationService classificationService,
            IntentSubQuestionSplitter splitter,
            RagIntentProperties properties,
            @Qualifier("intentClassificationExecutor") Executor executor) {
        this.treeRuntimeService = treeRuntimeService;
        this.classificationService = classificationService;
        this.splitter = splitter;
        this.properties = properties;
        this.executor = executor;
    }

    public IntentRecognitionResult recognize(String rewrittenQuestion) {
        List<String> subQuestions = splitter.split(
                rewrittenQuestion, properties.getMaxSubQuestions());
        if (subQuestions.isEmpty()) {
            return new IntentRecognitionResult(
                    List.of(), List.of(), List.of(), null, "没有可识别的子问题");
        }
        List<IntentCandidate> candidates = treeRuntimeService.loadTopicCandidates();
        if (candidates.isEmpty()) {
            return new IntentRecognitionResult(
                    subQuestions, List.of(), List.of(), null, "启用意图树中没有叶子 TOPIC");
        }

        List<CompletableFuture<ScoreBatch>> futures = subQuestions.stream()
                .map(question -> CompletableFuture.supplyAsync(
                                () -> new ScoreBatch(question,
                                        classificationService.score(question, candidates), false),
                                executor)
                        .orTimeout(properties.getClassificationTimeoutSeconds(), TimeUnit.SECONDS))
                .toList();

        List<ScoreBatch> batches = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            String question = subQuestions.get(i);
            try {
                batches.add(futures.get(i).join());
            } catch (CompletionException e) {
                log.warn("子问题意图分类失败: {}", question, e.getCause());
                batches.add(new ScoreBatch(question, List.of(), true));
            }
        }
        return select(candidates, subQuestions, batches);
    }

    private IntentRecognitionResult select(List<IntentCandidate> candidates,
                                           List<String> subQuestions,
                                           List<ScoreBatch> batches) {
        Map<String, IntentCandidate> candidateById = candidates.stream()
                .collect(Collectors.toMap(IntentCandidate::id, item -> item));
        List<String> failed = batches.stream()
                .filter(ScoreBatch::failed)
                .map(ScoreBatch::question)
                .toList();
        List<String> clarifications = new ArrayList<>();
        Map<String, IntentAccumulator> deduplicated = new LinkedHashMap<>();

        for (ScoreBatch batch : batches) {
            List<IntentScore> scores = batch.scores.stream()
                    .filter(score -> candidateById.containsKey(score.intentId()))
                    .filter(score -> score.score() >= properties.getMinScore())
                    .sorted(Comparator.comparingDouble(IntentScore::score).reversed())
                    .toList();
            if (scores.isEmpty()) {
                double bestBelowThreshold = batch.scores.stream()
                        .filter(score -> candidateById.containsKey(score.intentId()))
                        .mapToDouble(IntentScore::score)
                        .max()
                        .orElse(0);
                if (!batch.failed
                        && bestBelowThreshold >= properties.getClarifyThreshold()) {
                    clarifications.add(buildClarification(batch.question, batch.scores, candidateById));
                }
                continue;
            }
            if (scores.size() > 1
                    && scores.get(0).score() - scores.get(1).score()
                    < properties.getAmbiguityMargin()) {
                clarifications.add(buildClarification(batch.question, scores, candidateById));
                continue;
            }

            int limit = Math.max(1, properties.getMaxIntentsPerSubQuestion());
            for (IntentScore score : scores.stream().limit(limit).toList()) {
                IntentCandidate candidate = candidateById.get(score.intentId());
                deduplicated.computeIfAbsent(score.intentId(),
                                ignored -> new IntentAccumulator(candidate))
                        .offer(score.score(), batch.question);
            }
        }

        if (!clarifications.isEmpty()) {
            return new IntentRecognitionResult(
                    subQuestions, List.of(), failed,
                    String.join("\n", clarifications), null);
        }

        List<SelectedIntent> selected = deduplicated.values().stream()
                .map(IntentAccumulator::toSelected)
                .sorted(Comparator.comparingDouble(SelectedIntent::score).reversed())
                .limit(Math.max(1, properties.getMaxTotalIntents()))
                .toList();
        String fallback = selected.isEmpty()
                ? failed.size() == subQuestions.size()
                    ? "意图分类模型调用全部失败"
                    : "没有达到最低相关度的意图"
                : null;
        return new IntentRecognitionResult(
                subQuestions, selected, failed, null, fallback);
    }

    private String buildClarification(String question,
                                      List<IntentScore> scores,
                                      Map<String, IntentCandidate> candidates) {
        String choices = scores.stream()
                .sorted(Comparator.comparingDouble(IntentScore::score).reversed())
                .limit(2)
                .map(score -> candidates.get(score.intentId()))
                .filter(java.util.Objects::nonNull)
                .map(item -> "「" + item.name() + "」")
                .collect(Collectors.joining("，或"));
        return "关于“" + question + "”，您更想咨询" + choices + "？请补充更具体的信息。";
    }

    private record ScoreBatch(String question, List<IntentScore> scores, boolean failed) {
    }

    private static final class IntentAccumulator {
        private final IntentCandidate candidate;
        private double score;
        private final List<String> questions = new ArrayList<>();

        private IntentAccumulator(IntentCandidate candidate) {
            this.candidate = candidate;
        }

        private void offer(double value, String question) {
            score = Math.max(score, value);
            if (!questions.contains(question)) {
                questions.add(question);
            }
        }

        private SelectedIntent toSelected() {
            return new SelectedIntent(candidate.intent(), score, questions);
        }
    }
}
