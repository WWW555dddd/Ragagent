package org.example.testrag.qa.controller.vo;

import lombok.Builder;
import lombok.Data;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 基础问答链路统计。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QaTraceVO {

    private int vectorHits;

    private int bm25Hits;

    private int graphHits;

    private int rrfCandidates;

    private int rerankHits;

    private long elapsedMs;

    private String originalQuestion;

    private String rewrittenQuestion;

    private String keywordMappingSource;

    private int keywordMappingsApplied;

    private List<String> subQuestions;

    private List<String> selectedIntentCodes;

    private List<String> selectedIntentPaths;

    private List<String> selectedIntentKinds;

    private List<String> failedSubQuestions;

    private String routeMode;

    private String fallbackReason;

    private String clarificationQuestion;
}
