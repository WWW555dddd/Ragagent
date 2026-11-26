package org.example.testrag.rag.infra.mcp;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;

/**
 * 一个工具对应一个执行器，通过 MCP Client 远程调用。
 */
@Slf4j
public class McpClientToolExecutor implements McpToolExecutor {

    private final McpSyncClient client;
    private final Tool tool;
    private final String serverName;

    public McpClientToolExecutor(McpSyncClient client, Tool tool, String serverName) {
        this.client = client;
        this.tool = tool;
        this.serverName = serverName;
    }

    @Override
    public Tool getToolDefinition() {
        return tool;
    }

    @Override
    public CallToolResult execute(Map<String, Object> parameters) {
        try {
            CallToolResult result = client.callTool(new CallToolRequest(
                    tool.name(), parameters == null ? Map.of() : parameters));
            log.info("MCP 工具调用完成, server={}, toolId={}, error={}",
                    serverName, tool.name(), result.isError());
            return result;
        } catch (Exception e) {
            String reason = e.getMessage() == null
                    ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("MCP 工具调用异常, server={}, toolId={}, reason={}",
                    serverName, tool.name(), reason);
            return CallToolResult.builder()
                    .content(List.of(new TextContent("远程调用失败: " + reason)))
                    .isError(true)
                    .build();
        }
    }

    @Override
    public String getServerName() {
        return serverName;
    }
}
