package org.example.testrag.config;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * AI 嵌入模型配置（application.yml 中 ai.embedding 段）
 * <p>
 * 候选列表即系统指定的可选嵌入模型，供创建知识库时前端下拉选择
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ai.embedding")
public class AiEmbeddingProperties implements InitializingBean {

    /**
     * 默认嵌入模型 id（应与 candidates 中某项的 id 一致）
     */
    private String defaultModel;

    /**
     * 嵌入模型候选列表
     */
    private List<Candidate> candidates;

    @Override
    public void afterPropertiesSet() {
        if (!StringUtils.hasText(defaultModel)) {
            throw new IllegalStateException("ai.embedding.default-model 不能为空");
        }
        if (candidates == null || candidates.isEmpty()) {
            throw new IllegalStateException("ai.embedding.candidates 至少需要一个模型");
        }
        for (Candidate candidate : candidates) {
            if (candidate == null
                    || !StringUtils.hasText(candidate.getId())
                    || !StringUtils.hasText(candidate.getProvider())
                    || !StringUtils.hasText(candidate.getModel())
                    || candidate.getDimension() == null
                    || candidate.getDimension() <= 0) {
                throw new IllegalStateException("ai.embedding.candidates 存在不完整配置");
            }
        }
        boolean defaultExists = candidates.stream()
                .anyMatch(candidate -> defaultModel.equals(candidate.getId()));
        if (!defaultExists) {
            throw new IllegalStateException(
                    "ai.embedding.default-model 未在 candidates 中登记: " + defaultModel);
        }
    }

    /**
     * 嵌入模型候选项
     */
    @Data
    public static class Candidate {

        /**
         * 模型标识（创建知识库时写入 embedding_model 字段的值）
         */
        private String id;

        /**
         * 模型提供方，如 siliconflow
         */
        private String provider;

        /**
         * 提供方侧的真实模型名，如 Qwen/Qwen3-Embedding-8B
         */
        private String model;

        /**
         * 向量维度
         */
        private Integer dimension;

        /**
         * 优先级（越小越高）
         */
        private Integer priority;
    }
}
