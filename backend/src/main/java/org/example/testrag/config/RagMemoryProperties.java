package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 会话记忆与摘要配置。
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "rag.memory")
public class RagMemoryProperties {

    /** 单次问答最多加载多少条最近消息。 */
    private int recentMessageLimit = 8;

    /** 未摘要消息达到该数量后触发压缩。 */
    private int summaryTriggerMessages = 14;

    /** 压缩后保留不进入摘要的最近消息数。 */
    private int summaryKeepRecentMessages = 8;

    /** 摘要最大字符数。 */
    private int summaryMaxChars = 800;
}
