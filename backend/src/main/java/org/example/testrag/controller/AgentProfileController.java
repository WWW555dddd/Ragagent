package org.example.testrag.controller;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.controller.request.AgentProfileSaveRequest;
import org.example.testrag.controller.request.AgentPromptSaveRequest;
import org.example.testrag.controller.vo.AgentProfileListVO;
import org.example.testrag.controller.vo.AgentPromptConfigVO;
import org.example.testrag.service.AgentProfileAdminService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 智能体档案管理
 */
@RestController
@RequestMapping("/agents")
@RequiredArgsConstructor
public class AgentProfileController {

    private final AgentProfileAdminService agentProfileAdminService;

    /**
     * 创建智能体
     */
    @PostMapping
    public Result<String> create(@RequestBody AgentProfileSaveRequest requestParam) {
        return Results.success(agentProfileAdminService.create(requestParam));
    }

    /**
     * 查询智能体列表
     */
    @GetMapping
    public Result<AgentProfileListVO> list() {
        return Results.success(agentProfileAdminService.list());
    }

    /**
     * 更新智能体名称与描述
     */
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable("id") String id,
                               @RequestBody AgentProfileSaveRequest requestParam) {
        agentProfileAdminService.update(id, requestParam);
        return Results.success(null);
    }

    /**
     * 删除智能体（内置保护 + 激活中保护 + 级联清理提示词）
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") String id) {
        agentProfileAdminService.delete(id);
        return Results.success(null);
    }

    /**
     * 激活智能体（全局唯一生效态管理）
     */
    @PostMapping("/{id}/activate")
    public Result<Void> activate(@PathVariable("id") String id) {
        agentProfileAdminService.activate(id);
        return Results.success(null);
    }

    /**
     * 保存单个提示词槽位（内容留空恢复回落内置智能体）
     */
    @PutMapping("/{id}/prompts/{slotKey}")
    public Result<Void> savePrompt(@PathVariable("id") String id,
                                   @PathVariable("slotKey") String slotKey,
                                   @RequestBody AgentPromptSaveRequest requestParam) {
        agentProfileAdminService.savePrompt(id, slotKey, requestParam);
        return Results.success(null);
    }

    /**
     * 查询某智能体的全部槽位配置
     */
    @GetMapping("/{id}/prompts")
    public Result<AgentPromptConfigVO> loadPrompts(@PathVariable("id") String id) {
        return Results.success(agentProfileAdminService.loadPrompts(id));
    }

    /**
     * 查询内置智能体某槽位的默认内容（全局端点）
     */
    @GetMapping("/prompt-slots/{slotKey}/default")
    public Result<String> defaultPrompt(@PathVariable("slotKey") String slotKey) {
        return Results.success(agentProfileAdminService.defaultPrompt(slotKey));
    }
}
