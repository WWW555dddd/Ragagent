package org.example.testrag.config;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * Cross-encoder 重排模型参数。
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ai.rerank")
public class AiRerankProperties implements InitializingBean {

    private String model = "BAAI/bge-reranker-v2-m3";

    @Override
    public void afterPropertiesSet() {
        if (!StringUtils.hasText(model)) {
            throw new IllegalStateException("ai.rerank.model 不能为空");
        }
    }
}
