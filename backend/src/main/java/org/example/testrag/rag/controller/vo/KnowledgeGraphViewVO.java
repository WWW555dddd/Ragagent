package org.example.testrag.rag.controller.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 知识图谱可视化视图。
 */
@Data
@Builder
public class KnowledgeGraphViewVO {

    private List<Node> nodes;

    private List<Edge> edges;

    private boolean truncated;

    @Data
    @Builder
    public static class Node {
        private String id;
        private String name;
        private String type;
        private String description;
    }

    @Data
    @Builder
    public static class Edge {
        private String id;
        private String source;
        private String target;
        private String label;
        private String description;
    }
}
