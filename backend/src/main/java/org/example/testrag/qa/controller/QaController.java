package org.example.testrag.qa.controller;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.qa.controller.request.QaAskRequest;
import org.example.testrag.qa.controller.vo.QaAnswerVO;
import org.example.testrag.qa.service.QaService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 基础知识库问答入口。
 */
@RestController
@RequiredArgsConstructor
public class QaController {

    private final QaService qaService;

    @PostMapping("/qa/ask")
    public Result<QaAnswerVO> ask(@RequestBody QaAskRequest request) {
        return Results.success(qaService.ask(request));
    }
}
