package org.example.testrag.knowledge.controller.vo;

import lombok.Data;

/**
 * 系统可用嵌入模型前端返回对象
 */
@Data
public class EmbeddingModelVO {

    /**
     * 模型标识（创建知识库时提交的 embeddingModel 值）
     */
    private String id;

    /**
     * 模型提供方
     */
    private String provider;

    /**
     * 提供方侧的真实模型名
     */
    private String model;

    /**
     * 向量维度
     */
    private Integer dimension;

    /**
     * 是否默认模型
     */
    private Boolean defaultModel;
}
