package org.example.testrag.mcp.server.tool;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JsonSchema;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务状态查询 MCP 工具。
 */
@Configuration
public class ServiceStatusTool {

    private static final String TOOL_ID = "service_status_query";

    @Bean
    public McpServerFeatures.SyncToolSpecification serviceStatusToolSpecification(
            ServiceStatusProbe probe) {
        return new McpServerFeatures.SyncToolSpecification(
                buildTool(), (exchange, request) -> handleCall(probe, request));
    }

    private Tool buildTool() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("serviceName", Map.of(
                "type", "string",
                "description", "服务名称，例如 backend、postgres、redis、rocketmq、lightrag、storage；不填则查询全部"));
        properties.put("environment", Map.of(
                "type", "string",
                "description", "环境名称",
                "default", "local"));
        JsonSchema schema = new JsonSchema(
                "object", properties, List.of(), false, null, null);
        return Tool.builder()
                .name(TOOL_ID)
                .title("服务状态查询")
                .description("查询后端、数据库、Redis、RocketMQ、LightRAG、对象存储和 MCP Server 的连通状态")
                .inputSchema(schema)
                .build();
    }

    private CallToolResult handleCall(ServiceStatusProbe probe, CallToolRequest request) {
        Map<String, Object> args = request.arguments() == null
                ? Map.of() : request.arguments();
        try {
            String result = probe.check(
                    text(args, "serviceName"),
                    text(args, "environment"));
            return CallToolResult.builder()
                    .content(List.of(new TextContent(result)))
                    .isError(false)
                    .build();
        } catch (Exception e) {
            return CallToolResult.builder()
                    .content(List.of(new TextContent("服务状态查询失败：" + e.getMessage())))
                    .isError(true)
                    .build();
        }
    }

    private String text(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : value.toString();
    }
}
