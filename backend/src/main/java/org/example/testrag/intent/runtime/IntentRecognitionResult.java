package org.example.testrag.intent.runtime;

import java.util.List;

/**
 * 意图识别最终结果。澄清和兜底由后端明确返回。
 */
public record IntentRecognitionResult(
        List<String> subQuestions,
        List<SelectedIntent> selectedIntents,
        List<String> failedSubQuestions,
        String clarificationQuestion,
        String fallbackReason
) {
    public IntentRecognitionResult {
        subQuestions = subQuestions == null ? List.of() : List.copyOf(subQuestions);
        selectedIntents = selectedIntents == null ? List.of() : List.copyOf(selectedIntents);
        failedSubQuestions = failedSubQuestions == null ? List.of() : List.copyOf(failedSubQuestions);
    }

    public boolean needsClarification() {
        return clarificationQuestion != null && !clarificationQuestion.isBlank();
    }
}
