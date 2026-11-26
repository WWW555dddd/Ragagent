package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 执行架构配置
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "testrag.engine")
public class OrchestrationProperties {

    /**
     * 档位取值，可选 workflow（默认）/ agent，大小写不敏感
     */
    private String type = "workflow";

    public OrchestrationMode getMode() {
        return OrchestrationMode.of(type);
    }
}
