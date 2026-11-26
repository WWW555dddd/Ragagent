package org.example.testrag.rag.controller;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.rag.controller.vo.KnowledgeGraphViewVO;
import org.example.testrag.rag.core.graph.KnowledgeGraphQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识图谱可视化查询接口。
 */
@RestController
@RequiredArgsConstructor
public class KnowledgeGraphController {

    private final KnowledgeGraphQueryService graphQueryService;

    @GetMapping("/knowledge-graph/graph")
    public Result<KnowledgeGraphViewVO> graph(
            @RequestParam(required = false) String entity,
            @RequestParam(required = false) String collection,
            @RequestParam(required = false) String docId,
            @RequestParam(defaultValue = "2") int depth,
            @RequestParam(defaultValue = "200") int limit) {
        return Results.success(
                graphQueryService.getGraph(entity, collection, docId, depth, limit));
    }

    @GetMapping("/knowledge-graph/entities")
    public Result<List<String>> entities(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "40") int limit) {
        return Results.success(graphQueryService.searchEntities(keyword, limit));
    }
}
