package org.example.testrag.intent.runtime;

import java.util.List;

/**
 * 只负责给叶子意图与单条子问题的相关度打分。
 */
public interface IntentClassificationService {

    List<IntentScore> score(String subQuestion, List<IntentCandidate> candidates);
}
