package org.example.testrag.rag.infra.mcp;

import io.modelcontextprotocol.spec.McpSchema.Tool;

import java.util.List;
import java.util.Optional;

/**
 * MCP 工具注册表。
 */
public interface McpToolRegistry {

    void register(McpToolExecutor executor);

    void unregister(String toolId);

    void clear();

    Optional<McpToolExecutor> getExecutor(String toolId);

    List<McpToolExecutor> listAllExecutors();

    List<Tool> listAllTools();

    boolean contains(String toolId);

    int size();
}
