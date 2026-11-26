package org.example.testrag.rag.infra.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JsonSchema;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.example.testrag.intent.core.IntentNode;
import org.example.testrag.intent.enums.IntentKind;
import org.example.testrag.intent.runtime.SelectedIntent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpIntentExecutionServiceTest {

    @Test
    void shouldExecuteRegisteredToolAndReturnItsText() {
        McpToolRegistry registry = mock(McpToolRegistry.class);
        McpToolExecutor executor = mock(McpToolExecutor.class);
        McpParameterExtractor extractor = mock(McpParameterExtractor.class);
        Tool tool = tool();
        when(executor.getToolDefinition()).thenReturn(tool);
        when(registry.getExecutor("service_status_query"))
                .thenReturn(Optional.of(executor));
        when(extractor.extract(anyString(), eq(tool), any()))
                .thenReturn(McpExtractionResult.success(Map.of("serviceName", "all")));
        when(executor.execute(Map.of("serviceName", "all")))
                .thenReturn(CallToolResult.builder()
                        .content(List.of(new TextContent("全部服务正常")))
                        .isError(false)
                        .build());
        McpIntentExecutionService service =
                new McpIntentExecutionService(registry, extractor);

        McpToolCallResult result = service.execute(intent("service_status_query"));

        assertThat(result.success()).isTrue();
        assertThat(result.content()).isEqualTo("全部服务正常");
    }

    @Test
    void shouldReturnClarificationForMissingRequiredFields() {
        McpToolRegistry registry = mock(McpToolRegistry.class);
        McpToolExecutor executor = mock(McpToolExecutor.class);
        McpParameterExtractor extractor = mock(McpParameterExtractor.class);
        Tool tool = tool();
        when(executor.getToolDefinition()).thenReturn(tool);
        when(registry.getExecutor("permission_change_query"))
                .thenReturn(Optional.of(executor));
        when(extractor.extract(anyString(), eq(tool), any()))
                .thenReturn(McpExtractionResult.clarification(
                        Map.of(), List.of("account", "permissionType")));
        McpIntentExecutionService service =
                new McpIntentExecutionService(registry, extractor);

        McpToolCallResult result = service.execute(intent("permission_change_query"));

        assertThat(result.needsClarification()).isTrue();
        assertThat(result.error()).contains("account").contains("permissionType");
    }

    private SelectedIntent intent(String toolId) {
        return new SelectedIntent(
                IntentNode.builder()
                        .id("intent-" + toolId)
                        .name("MCP测试")
                        .kind(IntentKind.MCP)
                        .mcpToolId(toolId)
                        .paramPromptTemplate(toolId.equals("service_status_query")
                                ? "查询全部服务状态" : "给管理员授权")
                        .build(),
                0.9,
                List.of(toolId.equals("service_status_query")
                        ? "查询全部服务状态" : "给管理员授权"));
    }

    private Tool tool() {
        return Tool.builder()
                .name("test_tool")
                .description("测试工具")
                .inputSchema(new JsonSchema(
                        "object",
                        Map.of("serviceName", Map.of("type", "string")),
                        List.of(),
                        false,
                        null,
                        null))
                .build();
    }
}
