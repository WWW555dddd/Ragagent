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
 * 权限调整 MCP 工具。
 */
@Configuration
public class PermissionAdjustmentTool {

    private static final String TOOL_ID = "permission_change_query";

    @Bean
    public McpServerFeatures.SyncToolSpecification permissionAdjustmentToolSpecification(
            PermissionAdjustmentService service) {
        return new McpServerFeatures.SyncToolSpecification(
                buildTool(), (exchange, request) -> handleCall(service, request));
    }

    private Tool buildTool() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("account", Map.of(
                "type", "string",
                "description", "需要调整权限的账号或用户 ID"));
        properties.put("system", Map.of(
                "type", "string",
                "description", "目标系统名称，例如知识库、问答后台"));
        properties.put("role", Map.of(
                "type", "string",
                "description", "目标角色，例如管理员、审核员、普通用户"));
        properties.put("permissionType", Map.of(
                "type", "string",
                "description", "权限类型",
                "enum", List.of("menu", "data", "read", "write", "admin")));
        properties.put("operation", Map.of(
                "type", "string",
                "description", "权限操作：grant 授予、revoke 撤销、query 查询",
                "enum", List.of("grant", "revoke", "query"),
                "default", "grant"));
        JsonSchema schema = new JsonSchema(
                "object",
                properties,
                List.of("account", "system", "role", "permissionType"),
                false,
                null,
                null);
        return Tool.builder()
                .name(TOOL_ID)
                .title("权限调整")
                .description("查询、授予或撤销指定账号在目标系统中的角色权限")
                .inputSchema(schema)
                .build();
    }

    private CallToolResult handleCall(PermissionAdjustmentService service,
                                      CallToolRequest request) {
        Map<String, Object> args = request.arguments() == null
                ? Map.of() : request.arguments();
        String account = text(args, "account");
        String system = text(args, "system");
        String role = text(args, "role");
        String permissionType = text(args, "permissionType");
        String operation = text(args, "operation");
        if (account == null || system == null || role == null || permissionType == null) {
            return error("缺少必要参数：account、system、role、permissionType。");
        }
        try {
            return success(service.adjust(
                    account, system, role, permissionType, operation));
        } catch (Exception e) {
            return error("权限调整失败：" + e.getMessage());
        }
    }

    private String text(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null || value.toString().isBlank() ? null : value.toString();
    }

    private CallToolResult success(String text) {
        return CallToolResult.builder()
                .content(List.of(new TextContent(text)))
                .isError(false)
                .build();
    }

    private CallToolResult error(String text) {
        return CallToolResult.builder()
                .content(List.of(new TextContent(text)))
                .isError(true)
                .build();
    }
}
