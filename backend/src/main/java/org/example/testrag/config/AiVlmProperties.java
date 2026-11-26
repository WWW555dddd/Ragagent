package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 视觉大模型（VLM）配置（application.yml 中 ai.vlm 段）
 * <p>
 * 仅用于知识库入库期的「图生文」；提供方凭证复用 ai.providers.siliconflow
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ai.vlm")
public class AiVlmProperties {

    /**
     * VL 模型名，SiliconFlow 侧的真实模型标识，如 Qwen/Qwen2.5-VL-32B-Instruct
     */
    private String model = "Qwen/Qwen2.5-VL-32B-Instruct";
}
