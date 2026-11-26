package org.example.testrag.intent.runtime;

import org.example.testrag.intent.core.IntentNode;

/**
 * 只暴露给意图分类模型的候选叶子节点。
 */
public record IntentCandidate(IntentNode intent, String fullPath) {

    public String id() {
        return intent.getId();
    }

    public String name() {
        return intent.getName();
    }
}
