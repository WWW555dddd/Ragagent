package org.example.testrag.rag.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema.JsonSchema;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.example.testrag.rag.infra.chat.LLMService;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmMcpParameterExtractorTest {

    @Test
    void shouldExtractAndValidateRequiredParameters() {
        LLMService llm = mock(LLMService.class);
        when(llm.chat(any())).thenReturn("""
                {"account":"admin","system":"知识库","role":"管理员",
                 "permissionType":"admin","operation":"grant"}
                """);
        LlmMcpParameterExtractor extractor =
                new LlmMcpParameterExtractor(llm, new ObjectMapper());

        McpExtractionResult result = extractor.extract("给 admin 知识库管理员权限",
                permissionTool(), null);

        assertThat(result.status()).isEqualTo(McpExtractionResult.Status.SUCCESS);
        assertThat(result.parameters())
                .containsEntry("account", "admin")
                .containsEntry("permissionType", "admin")
                .containsEntry("operation", "grant");
    }

    @Test
    void shouldAskForMissingRequiredParameter() {
        LLMService llm = mock(LLMService.class);
        when(llm.chat(any())).thenReturn("""
                {"account":null,"system":"知识库","role":"管理员",
                 "permissionType":"admin"}
                """);
        LlmMcpParameterExtractor extractor =
                new LlmMcpParameterExtractor(llm, new ObjectMapper());

        McpExtractionResult result = extractor.extract("给我开通知识库管理员权限",
                permissionTool(), null);

        assertThat(result.status())
                .isEqualTo(McpExtractionResult.Status.NEED_CLARIFICATION);
        assertThat(result.missingRequired()).containsExactly("account");
    }

    @Test
    void shouldRejectIllegalEnumValue() {
        LLMService llm = mock(LLMService.class);
        when(llm.chat(any())).thenReturn("""
                {"account":"admin","system":"知识库","role":"管理员",
                 "permissionType":"super-owner"}
                """);
        LlmMcpParameterExtractor extractor =
                new LlmMcpParameterExtractor(llm, new ObjectMapper());

        assertThat(extractor.extract("给 admin 最高权限", permissionTool(), null).status())
                .isEqualTo(McpExtractionResult.Status.FAILED);
    }

    private Tool permissionTool() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("account", Map.of("type", "string"));
        properties.put("system", Map.of("type", "string"));
        properties.put("role", Map.of("type", "string"));
        properties.put("permissionType", Map.of(
                "type", "string",
                "enum", List.of("menu", "data", "read", "write", "admin")));
        properties.put("operation", Map.of(
                "type", "string",
                "enum", List.of("grant", "revoke", "query"),
                "default", "grant"));
        return Tool.builder()
                .name("permission_change_query")
                .description("权限调整")
                .inputSchema(new JsonSchema(
                        "object",
                        properties,
                        List.of("account", "system", "role", "permissionType"),
                        false,
                        null,
                        null))
                .build();
    }
}
