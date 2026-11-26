package org.example.testrag.rag.infra.mcp;

/**
 * MCP 工具调用结果。
 */
public record McpToolCallResult(
        String toolId,
        boolean success,
        String content,
        String error,
        boolean needsClarification
) {

    public static McpToolCallResult success(String toolId, String content) {
        return new McpToolCallResult(toolId, true, content, null, false);
    }

    public static McpToolCallResult unavailable(String toolId, String message) {
        return new McpToolCallResult(toolId, false, null, message, false);
    }

    public static McpToolCallResult clarification(String toolId, String question) {
        return new McpToolCallResult(toolId, false, null, question, true);
    }
}
