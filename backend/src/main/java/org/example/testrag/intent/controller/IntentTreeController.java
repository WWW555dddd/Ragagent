package org.example.testrag.intent.controller;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.intent.controller.request.IntentNodeBatchRequest;
import org.example.testrag.intent.controller.request.IntentNodeCreateRequest;
import org.example.testrag.intent.controller.request.IntentNodeUpdateRequest;
import org.example.testrag.intent.controller.vo.IntentNodeTreeVO;
import org.example.testrag.intent.service.IntentTreeService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 意图树控制器
 * 提供意图节点树的查询、创建、更新和删除功能
 */
@RestController
@RequestMapping("/intent-tree")
@RequiredArgsConstructor
public class IntentTreeController {

    private final IntentTreeService intentTreeService;

    /**
     * 获取完整的意图节点树
     */
    @GetMapping("/trees")
    public Result<List<IntentNodeTreeVO>> tree() {
        return Results.success(intentTreeService.getFullTree());
    }

    /**
     * 创建意图节点
     */
    @PostMapping
    public Result<String> createNode(@RequestBody IntentNodeCreateRequest requestParam) {
        return Results.success(intentTreeService.createNode(requestParam));
    }

    /**
     * 更新意图节点
     */
    @PutMapping("/{id}")
    public Result<Void> updateNode(@PathVariable("id") String id, @RequestBody IntentNodeUpdateRequest requestParam) {
        intentTreeService.updateNode(id, requestParam);
        return Results.success(null);
    }

    /**
     * 删除意图节点
     */
    @DeleteMapping("/{id}")
    public Result<Void> deleteNode(@PathVariable("id") String id) {
        intentTreeService.deleteNode(id);
        return Results.success(null);
    }

    /**
     * 批量启用节点
     */
    @PostMapping("/batch/enable")
    public Result<Void> batchEnable(@RequestBody IntentNodeBatchRequest requestParam) {
        intentTreeService.batchEnableNodes(requestParam.getIds());
        return Results.success(null);
    }

    /**
     * 批量停用节点
     */
    @PostMapping("/batch/disable")
    public Result<Void> batchDisable(@RequestBody IntentNodeBatchRequest requestParam) {
        intentTreeService.batchDisableNodes(requestParam.getIds());
        return Results.success(null);
    }

    /**
     * 批量删除节点
     */
    @PostMapping("/batch/delete")
    public Result<Void> batchDelete(@RequestBody IntentNodeBatchRequest requestParam) {
        intentTreeService.batchDeleteNodes(requestParam.getIds());
        return Results.success(null);
    }
}
