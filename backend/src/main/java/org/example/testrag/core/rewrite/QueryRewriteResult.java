package org.example.testrag.core.rewrite;

import java.util.List;

/**
 * 关键词改写结果。
 */
public record QueryRewriteResult(
        String originalQuestion,
        String rewrittenQuestion,
        List<String> appliedMappings,
        QueryRewriteSource source
) {

    public QueryRewriteResult {
        appliedMappings = appliedMappings == null ? List.of() : List.copyOf(appliedMappings);
    }

    public boolean changed() {
        return originalQuestion != null && !originalQuestion.equals(rewrittenQuestion);
    }
}
