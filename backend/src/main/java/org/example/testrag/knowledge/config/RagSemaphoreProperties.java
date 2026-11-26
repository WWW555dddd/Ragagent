package org.example.testrag.knowledge.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "rag.semaphore")
public class RagSemaphoreProperties {

    private PermitExpirableConfig documentUpload;

    @Data
    public static class PermitExpirableConfig {
        /** 信号量名（Redis key） */
        private String name;
        /** 最大并发数 */
        private int maxConcurrent;
        /** 获取许可最大等待秒数 */
        private int maxWaitSeconds;
        /** 许可租约秒数（超时自动归还） */
        private int leaseSeconds;
    }
}
