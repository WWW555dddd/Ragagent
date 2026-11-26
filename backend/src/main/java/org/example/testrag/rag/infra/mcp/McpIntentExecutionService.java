package org.example.testrag.rag.infra.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Content;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import lombok.RequiredArgsConstructor;
import org.example.testrag.intent.runtime.SelectedIntent;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

/**
 * MCP 意图执行：后端读取工具 ID、LLM 提取参数、后端校验后再调用工具。
 */
@Service
@RequiredArgsConstructor
public class McpIntentExecutionService {

    private final McpToolRegistry toolRegistry;
    private final McpParameterExtractor parameterExtractor;

    public McpToolCallResult execute(SelectedIntent selectedIntent) {
        String toolId = selectedIntent.intent().getMcpToolId();
        if (!StringUtils.hasText(toolId)) {
            return McpToolCallResult.clarification(
                    "", "该 MCP 意图尚未配置工具 ID，请先补充节点配置。");
        }
        McpToolExecutor executor = toolRegistry.getExecutor(toolId).orElse(null);
        if (executor == null) {
            return McpToolCallResult.unavailable(
                    toolId,
                    "MCP 工具未注册或 MCP Server 未连接，请检查 MCP Server 状态。");
        }
        String question = selectedIntent.subQuestions().isEmpty()
                ? selectedIntent.intent().getName()
                : String.join("；", selectedIntent.subQuestions());
        Tool tool = executor.getToolDefinition();
        McpExtractionResult extraction = parameterExtractor.extract(
                question, tool, selectedIntent.intent().getParamPromptTemplate());
        if (extraction.status() == McpExtractionResult.Status.NEED_CLARIFICATION) {
            String missing = extraction.missingRequired().isEmpty()
                    ? "必要信息" : String.join("、", extraction.missingRequired());
            return McpToolCallResult.clarification(
                    toolId,
                    "调用工具【" + toolId + "】还需要以下信息：" + missing
                            + "。请补充后再试。");
        }
        if (extraction.status() == McpExtractionResult.Status.FAILED) {
            return McpToolCallResult.unavailable(
                    toolId,
                    "未能为工具【" + toolId + "】生成合法参数，已跳过调用。");
        }
        CallToolResult result = executor.execute(extraction.parameters());
        String content = extractText(result);
        if (Boolean.TRUE.equals(result.isError())) {
            return McpToolCallResult.unavailable(
                    toolId,
                    StringUtils.hasText(content) ? content : "MCP 工具执行失败");
        }
        return McpToolCallResult.success(
                toolId,
                StringUtils.hasText(content) ? content : "MCP 工具执行成功，未返回文本内容。");
    }

    private String extractText(CallToolResult result) {
        if (result == null || result.content() == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (Content item : result.content()) {
            if (item instanceof TextContent text) {
                if (!builder.isEmpty()) {
                    builder.append('\n');
                }
                builder.append(text.text());
            }
        }
        return builder.toString().strip();
    }
}
