package org.example.testrag.rag.infra.embedding;

import java.util.List;

/**
 * 向量化服务接口
 * <p>
 * 使用场景：
 * - 文档切片后向量化写入向量库（Indexing，本阶段主用途）
 * - 查询问题向量化用于检索（Retrieval，后续阶段）
 * <p>
 * 注意事项：
 * - 带 modelId 的重载为**强约束版本**：模型必须已在 {@code ai.embedding.candidates} 登记，否则抛错，不回落到默认模型
 * - 批量接口返回结果与输入 texts 顺序严格一致
 */
public interface EmbeddingService {

    /**
     * 默认模型单文本向量化
     */
    List<Float> embed(String text);

    /**
     * 指定模型单文本向量化（不降级）
     *
     * @param modelId {@code ai.embedding.candidates[].id}
     */
    List<Float> embed(String text, String modelId);

    /**
     * 默认模型批量向量化
     */
    List<List<Float>> embedBatch(List<String> texts);

    /**
     * 指定模型批量向量化（不降级）
     */
    List<List<Float>> embedBatch(List<String> texts, String modelId);

    /**
     * 默认模型维度；无候选时返回 0
     */
    default int dimension() {
        return 0;
    }
}
