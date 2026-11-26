package org.example.testrag.rag.infra.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;

import java.util.Map;

/**
 * 已注册 MCP 工具的统一执行接口。
 */
public interface McpToolExecutor {

    Tool getToolDefinition();

    CallToolResult execute(Map<String, Object> parameters);

    String getServerName();

    default String getToolId() {
        return getToolDefinition().name();
    }
}
