package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * RAG 系统默认配置（application.yml 中 rag.default 段）
 * <p>
 * 维度是**部署级硬约束**：既决定 pgvector 建表列宽，也由 {@code VectorTarget} 携带做写入前维度校验，
 * 两处必须一致（当前均为 1536）
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "rag.default")
public class RagDefaultProperties {

    /**
     * 默认向量集合名称（共享表模型下仅作缺省逻辑名）
     */
    private String collectionName;

    /**
     * 向量维度，须与 embedding 模型输出维度一致
     */
    private Integer dimension;

    /**
     * 向量相似度度量类型，如 COSINE
     */
    private String metricType;
}
