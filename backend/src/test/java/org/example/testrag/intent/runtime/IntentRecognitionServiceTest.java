package org.example.testrag.intent.runtime;

import org.example.testrag.config.RagIntentProperties;
import org.example.testrag.intent.core.IntentNode;
import org.example.testrag.intent.enums.IntentKind;
import org.example.testrag.intent.enums.IntentLevel;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IntentRecognitionServiceTest {

    @Test
    void shouldFilterDeduplicateAndMergeSubQuestionMatches() {
        IntentCandidate first = candidate("intent-a", "意图A");
        IntentCandidate second = candidate("intent-b", "意图B");
        IntentTreeRuntimeService tree = mock(IntentTreeRuntimeService.class);
        IntentClassificationService classifier = mock(IntentClassificationService.class);
        when(tree.loadTopicCandidates()).thenReturn(List.of(first, second));
        when(classifier.score(eq("如何申请账号？"), anyList()))
                .thenReturn(List.of(new IntentScore("intent-a", 0.91)));
        when(classifier.score(eq("如何调整权限？"), anyList()))
                .thenReturn(List.of(
                        new IntentScore("intent-a", 0.88),
                        new IntentScore("intent-b", 0.72),
                        new IntentScore("unknown", 1.0)));

        IntentRecognitionService service = new IntentRecognitionService(
                tree, classifier, new IntentSubQuestionSplitter(),
                new RagIntentProperties(), Runnable::run);

        IntentRecognitionResult result = service.recognize("如何申请账号？如何调整权限？");

        assertThat(result.needsClarification()).isFalse();
        assertThat(result.selectedIntents()).hasSize(2);
        SelectedIntent firstIntent = result.selectedIntents().stream()
                .filter(item -> item.intent().getId().equals("intent-a"))
                .findFirst().orElseThrow();
        assertThat(firstIntent.score()).isEqualTo(0.91);
        assertThat(firstIntent.subQuestions()).hasSize(2);
    }

    @Test
    void shouldAskForClarificationWhenTopScoresAreTooClose() {
        IntentCandidate first = candidate("intent-a", "制度咨询");
        IntentCandidate second = candidate("intent-b", "流程咨询");
        IntentTreeRuntimeService tree = mock(IntentTreeRuntimeService.class);
        IntentClassificationService classifier = mock(IntentClassificationService.class);
        when(tree.loadTopicCandidates()).thenReturn(List.of(first, second));
        when(classifier.score(eq("这个怎么处理？"), anyList())).thenReturn(List.of(
                new IntentScore("intent-a", 0.80),
                new IntentScore("intent-b", 0.79)));

        IntentRecognitionService service = new IntentRecognitionService(
                tree, classifier, new IntentSubQuestionSplitter(),
                new RagIntentProperties(), Runnable::run);

        IntentRecognitionResult result = service.recognize("这个怎么处理？");

        assertThat(result.needsClarification()).isTrue();
        assertThat(result.clarificationQuestion()).contains("制度咨询", "流程咨询");
    }

    private IntentCandidate candidate(String id, String name) {
        IntentNode node = IntentNode.builder()
                .id(id)
                .name(name)
                .fullPath("领域 → 分类 → " + name)
                .level(IntentLevel.TOPIC)
                .kind(IntentKind.KB)
                .build();
        return new IntentCandidate(node, node.getFullPath());
    }
}
