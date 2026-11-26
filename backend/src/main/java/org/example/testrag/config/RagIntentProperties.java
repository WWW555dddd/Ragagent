package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 意图识别、筛选和并行调用的运行参数。
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "rag.intent")
public class RagIntentProperties {

    /** 低于该分数的意图直接过滤。 */
    private double minScore = 0.55;

    /** 低于 minScore 但仍高于该值时，生成澄清问题。 */
    private double clarifyThreshold = 0.35;

    /** 前两名分数差低于该值时视为不够明确。 */
    private double ambiguityMargin = 0.03;

    /** 单个子问题最多保留的意图数。 */
    private int maxIntentsPerSubQuestion = 2;

    /** 整次查询最多执行的意图数。 */
    private int maxTotalIntents = 5;

    /** 单次查询最多拆分的子问题数。 */
    private int maxSubQuestions = 5;

    /** 单次意图分类调用超时时间。 */
    private int classificationTimeoutSeconds = 25;
}
