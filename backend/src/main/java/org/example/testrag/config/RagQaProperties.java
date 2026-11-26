package org.example.testrag.config;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 基础 RAG 问答链路参数。
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "rag.qa")
public class RagQaProperties implements InitializingBean {

    /** 向量召回候选数。 */
    private int vectorTopK = 30;

    /** BM25 召回候选数。 */
    private int bm25TopK = 30;

    /** 知识图谱召回候选数。 */
    private int graphTopK = 30;

    /** RRF 融合后送入重排的候选数。 */
    private int rrfTopK = 30;

    /** 重排后进入提示词的参考块数。 */
    private int rerankTopK = 5;

    /** RRF 平滑常数，常用值为 60。 */
    private int rrfK = 60;

    private double vectorWeight = 1.0;

    private double bm25Weight = 1.0;

    private double graphWeight = 1.0;

    /** 单个参考块最多注入的字符数。 */
    private int maxChunkChars = 3000;

    /** 所有参考块合计最多注入的字符数。 */
    private int maxContextChars = 12000;

    /** 用户问题最大字符数。 */
    private int maxQuestionChars = 4000;

    /** 自定义系统提示词最大字符数。 */
    private int maxSystemPromptChars = 8000;

    @Override
    public void afterPropertiesSet() {
        requirePositive(vectorTopK, "rag.qa.vector-top-k");
        requirePositive(bm25TopK, "rag.qa.bm25-top-k");
        requirePositive(graphTopK, "rag.qa.graph-top-k");
        requirePositive(rrfTopK, "rag.qa.rrf-top-k");
        requirePositive(rerankTopK, "rag.qa.rerank-top-k");
        requirePositive(rrfK, "rag.qa.rrf-k");
        requirePositive(maxChunkChars, "rag.qa.max-chunk-chars");
        requirePositive(maxContextChars, "rag.qa.max-context-chars");
        requirePositive(maxQuestionChars, "rag.qa.max-question-chars");
        requirePositive(maxSystemPromptChars, "rag.qa.max-system-prompt-chars");
        if (rerankTopK > rrfTopK) {
            throw new IllegalStateException("rag.qa.rerank-top-k 不能大于 rag.qa.rrf-top-k");
        }
        if (maxChunkChars > maxContextChars) {
            throw new IllegalStateException("rag.qa.max-chunk-chars 不能大于 rag.qa.max-context-chars");
        }
        if (!Double.isFinite(vectorWeight) || vectorWeight < 0
                || !Double.isFinite(bm25Weight) || bm25Weight < 0
                || !Double.isFinite(graphWeight) || graphWeight < 0
                || (vectorWeight == 0 && bm25Weight == 0 && graphWeight == 0)) {
            throw new IllegalStateException("RRF 通道权重必须为非负有限数，且至少一个大于 0");
        }
    }

    private static void requirePositive(int value, String key) {
        if (value <= 0) {
            throw new IllegalStateException(key + " 必须大于 0");
        }
    }
}
