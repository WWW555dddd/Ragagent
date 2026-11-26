package org.example.testrag.intent.runtime;

import org.example.testrag.intent.core.IntentNode;

import java.util.List;

/**
 * 后端筛选后的确定意图。
 */
public record SelectedIntent(
        IntentNode intent,
        double score,
        List<String> subQuestions
) {
    public SelectedIntent {
        subQuestions = subQuestions == null ? List.of() : List.copyOf(subQuestions);
    }
}
