package org.example.testrag.rag.controller;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.rag.controller.vo.McpToolVO;
import org.example.testrag.rag.infra.mcp.McpClientManager;
import org.example.testrag.rag.infra.mcp.McpToolExecutor;
import org.example.testrag.rag.infra.mcp.McpToolRegistry;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * MCP 工具查看与连接刷新接口。
 */
@RestController
@RequiredArgsConstructor
public class McpAdminController {

    private final McpToolRegistry toolRegistry;
    private final McpClientManager clientManager;

    @GetMapping("/mcp/tools")
    public Result<List<McpToolVO>> tools() {
        return Results.success(toolRegistry.listAllExecutors().stream()
                .map(this::toVO)
                .toList());
    }

    @PostMapping("/mcp/reload")
    public Result<List<McpToolVO>> reload() {
        clientManager.refresh();
        return tools();
    }

    private McpToolVO toVO(McpToolExecutor executor) {
        return new McpToolVO(
                executor.getToolId(),
                executor.getToolDefinition().name(),
                executor.getToolDefinition().description(),
                executor.getServerName(),
                executor.getToolDefinition().inputSchema());
    }
}
