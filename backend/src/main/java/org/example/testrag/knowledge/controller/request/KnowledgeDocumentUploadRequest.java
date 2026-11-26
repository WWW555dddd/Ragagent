package org.example.testrag.knowledge.controller.request;

import lombok.Data;

/**
 * 文档上传请求
 * <p>sourceType=file 走 multipart 上传；sourceType=url 走远程拉取（本版暂不支持）
 */
@Data
public class KnowledgeDocumentUploadRequest {

    /** 来源类型：file / url */
    private String sourceType;

    /** 来源位置（URL，sourceType=url 时必填） */
    private String sourceLocation;

    /** 是否开启定时拉取（依赖调度模块 6.6，本版 TODO） */
    private Boolean scheduleEnabled;

    /** 定时表达式 cron（同上） */
    private String scheduleCron;

    /** 处理模式：chunk / pipeline（pipeline 本版暂不支持） */
    private String processMode;

    /**
     * 摄取配置 JSON，仅 processMode=chunk 时有效
     * <p>形如 {"parseProfile":"fast","maxChars":512,"overlapChars":64}，缺省走系统默认预算
     */
    private String ingestionSpec;

    /** Pipeline ID（processMode=pipeline 时必填，本版暂不支持） */
    private String pipelineId;
}
