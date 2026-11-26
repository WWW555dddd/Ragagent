package org.example.testrag.rag.infra.embedding;

import org.example.testrag.config.AiEmbeddingProperties;
import org.example.testrag.config.AiProviderProperties;

import java.util.List;

/**
 * 文本嵌入客户端接口
 * <p>
 * 一个提供方一个实现，按 {@link #provider()} 与 {@code ai.embedding.candidates[].provider} 对齐；
 * 候选（模型名 / 维度）与凭证（url / api-key / endpoint）由调用方解析后传入，客户端只管发请求
 */
public interface EmbeddingClient {

    /**
     * 提供商标识，须与 {@code ai.embedding.candidates[].provider} 一致，如 siliconflow
     */
    String provider();

    /**
     * 单文本向量化
     *
     * @param text      待向量化文本
     * @param candidate 嵌入模型候选（提供 model 真名与 dimension）
     * @param provider  提供方凭证（提供 url / api-key / endpoint）
     * @return 向量
     */
    List<Float> embed(String text, AiEmbeddingProperties.Candidate candidate, AiProviderProperties.Provider provider);

    /**
     * 批量向量化，结果与入参顺序严格一致
     */
    List<List<Float>> embedBatch(List<String> texts, AiEmbeddingProperties.Candidate candidate,
                                AiProviderProperties.Provider provider);
}
