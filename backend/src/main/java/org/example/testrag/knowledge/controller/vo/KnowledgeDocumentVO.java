package org.example.testrag.knowledge.controller.vo;

import lombok.Data;

import java.util.Date;

/**
 * 知识库文档视图对象
 */
@Data
public class KnowledgeDocumentVO {

    private String id;
    private String kbId;
    private String docName;
    private String sourceType;
    private String sourceLocation;
    private Integer scheduleEnabled;
    private String scheduleCron;
    private Boolean enabled;
    private Integer chunkCount;
    private String fileUrl;
    private String fileType;
    private Long fileSize;
    private String processMode;
    private String ingestionSpec;
    private String pipelineId;
    private String status;
    private String createdBy;
    private String updatedBy;
    private Date createTime;
    private Date updateTime;

    /**
     * 是否存在被手工编辑过的分块
     * <p>第一版暂不填充（依赖 t_knowledge_chunk 表，随页面 3 就绪后补），返回 null
     */
    private Boolean chunksEdited;
}
