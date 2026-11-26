package org.example.testrag.rag.infra.mcp;

import io.modelcontextprotocol.spec.McpSchema.Tool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 线程安全的 MCP 工具注册表。
 */
@Slf4j
@Component
public class DefaultMcpToolRegistry implements McpToolRegistry {

    private final Map<String, McpToolExecutor> executors = new ConcurrentHashMap<>();

    @Override
    public void register(McpToolExecutor executor) {
        if (executor == null || executor.getToolDefinition() == null
                || !StringUtils.hasText(executor.getToolId())) {
            return;
        }
        McpToolExecutor previous = executors.put(executor.getToolId(), executor);
        if (previous != null) {
            log.warn("MCP 工具 ID 重复，已覆盖: {}", executor.getToolId());
        } else {
            log.info("MCP 工具注册成功: id={}, server={}",
                    executor.getToolId(), executor.getServerName());
        }
    }

    @Override
    public void unregister(String toolId) {
        executors.remove(toolId);
    }

    @Override
    public void clear() {
        executors.clear();
    }

    @Override
    public Optional<McpToolExecutor> getExecutor(String toolId) {
        return Optional.ofNullable(executors.get(toolId));
    }

    @Override
    public List<McpToolExecutor> listAllExecutors() {
        return executors.values().stream()
                .sorted(java.util.Comparator.comparing(McpToolExecutor::getToolId))
                .toList();
    }

    @Override
    public List<Tool> listAllTools() {
        return listAllExecutors().stream().map(McpToolExecutor::getToolDefinition).toList();
    }

    @Override
    public boolean contains(String toolId) {
        return executors.containsKey(toolId);
    }

    @Override
    public int size() {
        return executors.size();
    }
}
