package org.example.testrag.qa.controller.request;

import lombok.Data;

/**
 * 推荐追问请求。
 */
@Data
public class QaRecommendationRequest {

    private String conversationId;

    private Integer count = 3;
}
