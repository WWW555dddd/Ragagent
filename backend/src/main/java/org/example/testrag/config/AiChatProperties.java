package org.example.testrag.config;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * 基础问答使用的文本生成模型参数。
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ai.chat")
public class AiChatProperties implements InitializingBean {

    private String model = "Qwen/Qwen2.5-7B-Instruct";

    private Double temperature = 0.2;

    private Integer maxTokens = 1024;

    @Override
    public void afterPropertiesSet() {
        if (!StringUtils.hasText(model)) {
            throw new IllegalStateException("ai.chat.model 不能为空");
        }
        if (temperature == null || !Double.isFinite(temperature)
                || temperature < 0 || temperature > 2) {
            throw new IllegalStateException("ai.chat.temperature 必须在 0 到 2 之间");
        }
        if (maxTokens == null || maxTokens <= 0) {
            throw new IllegalStateException("ai.chat.max-tokens 必须大于 0");
        }
    }
}
