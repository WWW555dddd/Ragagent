package org.example.testrag.service;

import org.example.testrag.controller.request.AgentProfileSaveRequest;
import org.example.testrag.controller.request.AgentPromptSaveRequest;
import org.example.testrag.controller.vo.AgentProfileListVO;
import org.example.testrag.controller.vo.AgentPromptConfigVO;

/**
 * 智能体档案管理 Service
 */
public interface AgentProfileAdminService {

    /**
     * 创建智能体
     *
     * @param requestParam 名称/描述/头像
     * @return 新建记录 id
     */
    String create(AgentProfileSaveRequest requestParam);

    /**
     * 查询智能体列表
     *
     * @return 列表，附带当前执行架构与生效槽位总数
     */
    AgentProfileListVO list();

    /**
     * 更新智能体名称与描述
     *
     * @param id           智能体 id
     * @param requestParam 名称/描述/头像（均可选；description/avatar 传 null 表示清空）
     */
    void update(String id, AgentProfileSaveRequest requestParam);

    /**
     * 删除智能体（内置保护 + 激活中保护 + 级联清理提示词）
     *
     * @param id 智能体 id
     */
    void delete(String id);

    /**
     * 激活智能体（全局唯一 active 态管理：其他 active 置 0，目标置 1）
     *
     * @param id 智能体 id
     */
    void activate(String id);

    /**
     * 保存单个提示词槽位（内容留空恢复回落内置智能体）
     */
    void savePrompt(String id, String slotKey, AgentPromptSaveRequest requestParam);

    /**
     * 查询某智能体的全部槽位配置（含元数据 + 生效判定）
     */
    AgentPromptConfigVO loadPrompts(String id);

    /**
     * 查询内置智能体某槽位的默认内容（全局端点，不绑 agentId）
     */
    String defaultPrompt(String slotKey);
}
