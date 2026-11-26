package org.example.testrag.rag.controller.vo;

import io.modelcontextprotocol.spec.McpSchema.JsonSchema;

/**
 * MCP 工具注册信息。
 */
public record McpToolVO(String id,
                        String name,
                        String description,
                        String server,
                        JsonSchema inputSchema) {
}
