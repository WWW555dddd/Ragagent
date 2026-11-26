package org.example.testrag.rag.infra.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.Implementation;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * MCP Client 生命周期管理：连接、初始化、发现工具并注册，关闭时释放连接。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
@EnableConfigurationProperties(McpClientProperties.class)
public class McpClientManager {

    private final McpClientProperties properties;
    private final McpToolRegistry toolRegistry;
    private final List<McpSyncClient> clients = new CopyOnWriteArrayList<>();

    @PostConstruct
    public void initialize() {
        refresh();
    }

    public synchronized void refresh() {
        closeClients();
        toolRegistry.clear();
        if (!properties.isEnabled()) {
            log.info("MCP Client 已关闭");
            return;
        }
        for (McpClientProperties.ServerConfig server : properties.getServers()) {
            if (server.isEnabled() && StringUtils.hasText(server.getUrl())) {
                connectServer(server);
            }
        }
        log.info("MCP Client 初始化完成，共注册 {} 个工具", toolRegistry.size());
    }

    private void connectServer(McpClientProperties.ServerConfig server) {
        String url = normalizeUrl(server.getUrl());
        log.info("连接 MCP Server: name={}, url={}", server.getName(), url);
        try {
            HttpClientStreamableHttpTransport transport =
                    HttpClientStreamableHttpTransport.builder(url)
                            .connectTimeout(Duration.ofSeconds(
                                    Math.max(1, properties.getConnectTimeoutSeconds())))
                            .build();
            McpSyncClient client = McpClient.sync(transport)
                    .clientInfo(new Implementation(
                            properties.getClientName(),
                            properties.getClientVersion()))
                    .initializationTimeout(Duration.ofSeconds(
                            Math.max(1, properties.getConnectTimeoutSeconds())))
                    .requestTimeout(Duration.ofSeconds(
                            Math.max(1, properties.getRequestTimeoutSeconds())))
                    .build();
            client.initialize();
            clients.add(client);

            ListToolsResult result = client.listTools();
            if (result.tools() == null || result.tools().isEmpty()) {
                log.warn("MCP Server [{}] 未返回工具", server.getName());
                return;
            }
            result.tools().forEach(tool ->
                    toolRegistry.register(new McpClientToolExecutor(
                            client, tool, server.getName())));
            log.info("MCP Server [{}] 工具发现完成，count={}",
                    server.getName(), result.tools().size());
        } catch (Exception e) {
            log.warn("连接 MCP Server [{}] 失败: {}", server.getName(), e.getMessage());
        }
    }

    private String normalizeUrl(String raw) {
        String value = raw.trim();
        return value.endsWith("/mcp") ? value : value.replaceAll("/+$", "") + "/mcp";
    }

    private void closeClients() {
        for (McpSyncClient client : clients) {
            try {
                client.close();
            } catch (Exception e) {
                log.warn("关闭 MCP Client 失败: {}", e.getMessage());
            }
        }
        clients.clear();
    }

    @PreDestroy
    public void destroy() {
        closeClients();
    }
}
