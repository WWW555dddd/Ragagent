package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 智能体新建与改名请求
 */
@Data
public class AgentProfileSaveRequest {

    /**
     * 智能体名称（全局唯一）
     */
    private String name;

    /**
     * 描述（可选，null 或空串表示无描述）
     */
    private String description;

    /**
     * 头像预设标识，由前端从预设表中挑选
     */
    private String avatar;
}
