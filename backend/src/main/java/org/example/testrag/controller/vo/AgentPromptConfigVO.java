package org.example.testrag.controller.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Set;

/**
 * 某智能体的槽位配置，槽位元数据与生效判定一并下发
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AgentPromptConfigVO {

    private String agentId;

    /**
     * 智能体名称
     */
    private String agentName;

    /**
     * 是否内置
     */
    private Boolean builtin;

    /**
     * 内置智能体的名称，前端文案要指名道姓说清空后沿用谁
     */
    private String defaultAgentName;

    /**
     * 当前执行架构，取自 testrag.engine.type，仅供展示
     */
    private String mode;

    private List<Slot> slots;

    /**
     * 单个槽位配置，含元数据 + 自身内容 + 生效判定
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Slot {

        /**
         * 槽位枚举值（与 AgentPromptSlot.name() 一致）
         */
        private String slotKey;

        /**
         * 展示名称
         */
        private String displayName;

        /**
         * 控制台分栏：WORKFLOW / AGENT / COMMON
         */
        private String group;

        private String groupName;

        /**
         * 该槽位在当前架构下是否生效
         */
        private Boolean effective;

        /**
         * 未生效原因，生效时为 null
         */
        private String inactiveReason;

        /**
         * 必需占位符集合（保存时校验用）
         */
        private Set<String> requiredPlaceholders;

        /**
         * 本智能体自身配置的内容，空串表示未配置并回落内置
         */
        private String content;
    }
}
