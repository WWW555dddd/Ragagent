package org.example.testrag.qa.controller;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.qa.controller.request.QaRecommendationRequest;
import org.example.testrag.qa.service.QaRecommendationService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 推荐追问独立接口。
 */
@RestController
@RequiredArgsConstructor
public class QaRecommendationController {

    private final QaRecommendationService recommendationService;

    @PostMapping("/qa/recommendations")
    public Result<List<String>> generate(@RequestBody QaRecommendationRequest request) {
        if (request == null) {
            return Results.success(List.of());
        }
        int count = request.getCount() == null ? 3 : request.getCount();
        return Results.success(recommendationService.generate(request.getConversationId(), count));
    }
}
