package org.example.testrag.qa.service;

import java.util.List;

/**
 * 独立推荐追问生成任务。
 */
public interface QaRecommendationService {

    List<String> generate(String conversationId, int count);
}
