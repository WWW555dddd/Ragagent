package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * AI 提供方配置（application.yml 中 ai.providers 段）
 * <p>
 * 每个提供方一个 URL + api-key + 端点路径；chat / embedding / vlm 均复用同一提供方凭证
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ai.providers")
public class AiProviderProperties {

    /**
     * SiliconFlow 提供方
     */
    private Provider siliconflow;

    @Data
    public static class Provider {

        /**
         * 提供方根地址，如 https://api.siliconflow.cn
         */
        private String url;

        /**
         * API key
         */
        private String apiKey;

        /**
         * 端点路径
         */
        private Endpoints endpoints;

        @Data
        public static class Endpoints {

            /**
             * 对话补全端点（VL 模型走同一端点），如 /v1/chat/completions
             */
            private String chat;

            /**
             * 向量化端点，如 /v1/embeddings
             */
            private String embedding;

            /**
             * Cross-encoder 重排端点，如 /v1/rerank
             */
            private String rerank;
        }
    }
}
