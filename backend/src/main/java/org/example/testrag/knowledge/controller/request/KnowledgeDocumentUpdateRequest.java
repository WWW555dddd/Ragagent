package org.example.testrag.knowledge.controller.request;

import lombok.Data;

/**
 * 知识库文档更新请求参数
 * <p>选择性更新：null 字段保持原值
 */
@Data
public class KnowledgeDocumentUpdateRequest {

    /** 文档名称（必填） */
    private String docName;

    /** 处理模式：chunk / pipeline（传了才动，不传不改） */
    private String processMode;

    /** 摄取配置 JSON（仅 processMode=chunk 时生效，经 IngestionSpecCodec 归一化后落库） */
    private String ingestionSpec;

    /** 来源地址（仅 URL 类型文档可编辑） */
    private String sourceLocation;

    /** 是否启用定时拉取：1 启用 / 0 停用（仅 URL 类型文档可编辑） */
    private Integer scheduleEnabled;

    /** 定时拉取 Cron 表达式（仅 URL 类型文档可编辑） */
    private String scheduleCron;
}
