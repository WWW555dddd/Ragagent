package org.example.testrag.rag.infra.mcp;

import java.util.List;
import java.util.Map;

/**
 * MCP 参数提取三态结果。
 */
public record McpExtractionResult(Status status,
                                  Map<String, Object> parameters,
                                  List<String> missingRequired) {

    public enum Status {
        SUCCESS,
        NEED_CLARIFICATION,
        FAILED
    }

    public static McpExtractionResult success(Map<String, Object> parameters) {
        return new McpExtractionResult(Status.SUCCESS, parameters, List.of());
    }

    public static McpExtractionResult clarification(Map<String, Object> parameters,
                                                     List<String> missingRequired) {
        return new McpExtractionResult(
                Status.NEED_CLARIFICATION, parameters, List.copyOf(missingRequired));
    }

    public static McpExtractionResult failed() {
        return new McpExtractionResult(Status.FAILED, Map.of(), List.of());
    }
}
