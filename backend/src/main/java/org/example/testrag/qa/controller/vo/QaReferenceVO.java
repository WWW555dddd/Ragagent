package org.example.testrag.qa.controller.vo;

import lombok.Builder;
import lombok.Data;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

/**
 * 最终进入提示词的参考块。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QaReferenceVO {

    private String chunkId;

    private String docId;

    private String docName;

    private Integer chunkIndex;

    private String collectionName;

    private String content;

    private Double rerankScore;
}
