package org.example.testrag.rag.infra.mcp;

import io.modelcontextprotocol.spec.McpSchema.Tool;

/**
 * MCP 工具参数提取接口。
 */
public interface McpParameterExtractor {

    McpExtractionResult extract(String question, Tool tool, String customPromptTemplate);
}
