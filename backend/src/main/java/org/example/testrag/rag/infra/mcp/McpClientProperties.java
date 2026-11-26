package org.example.testrag.rag.infra.mcp;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * MCP Client 配置。
 */
@Data
@ConfigurationProperties(prefix = "rag.mcp")
public class McpClientProperties {

    private boolean enabled = true;

    private String clientName = "testrag-backend";

    private String clientVersion = "1.0.0";

    private int connectTimeoutSeconds = 5;

    private int requestTimeoutSeconds = 30;

    private List<ServerConfig> servers = new ArrayList<>();

    @Data
    public static class ServerConfig {
        private String name;
        private String url;
        private boolean enabled = true;
    }
}
