package org.example.testrag.intent.runtime;

/**
 * LLM 返回并经过后端校验的单个意图相关度。
 */
public record IntentScore(String intentId, double score) {
}
