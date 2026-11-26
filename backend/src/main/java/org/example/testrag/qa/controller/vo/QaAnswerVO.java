package org.example.testrag.qa.controller.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 基础问答结果。
 */
@Data
@Builder
public class QaAnswerVO {

    private String answer;

    private List<QaReferenceVO> references;

    private QaTraceVO trace;
}
