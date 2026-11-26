package org.example.testrag.intent.runtime;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 规则化拆分改写后的多个子问题，不额外依赖一次 LLM 改写。
 */
@Component
public class IntentSubQuestionSplitter {

    public List<String> split(String question, int maxQuestions) {
        if (!StringUtils.hasText(question)) {
            return List.of();
        }
        String normalized = question.replace("\r", "").strip();
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        for (String part : normalized.split("(?<=[?？!！;；。])|\\n+")) {
            String value = part.strip();
            if (!value.isEmpty()) {
                parts.add(value);
            }
            if (parts.size() >= Math.max(1, maxQuestions)) {
                break;
            }
        }
        if (parts.isEmpty()) {
            parts.add(normalized);
        }
        return List.copyOf(parts);
    }
}
