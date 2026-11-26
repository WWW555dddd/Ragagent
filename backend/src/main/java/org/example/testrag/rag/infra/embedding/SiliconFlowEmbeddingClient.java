package org.example.testrag.rag.infra.embedding;

import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * SiliconFlow 嵌入客户端：OpenAI 兼容 {@code /v1/embeddings}
 * <p>
 * 凭证复用 {@code ai.providers.siliconflow}；单次请求批量上限 32
 */
@Service
public class SiliconFlowEmbeddingClient extends AbstractOpenAIStyleEmbeddingClient {

    public SiliconFlowEmbeddingClient(@Qualifier("syncHttpClient") OkHttpClient httpClient,
                                      ObjectMapper objectMapper) {
        super(httpClient, objectMapper);
    }

    @Override
    public String provider() {
        return "siliconflow";
    }

    @Override
    protected int maxBatchSize() {
        return 32;
    }
}
