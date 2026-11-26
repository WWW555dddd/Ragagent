package org.example.testrag.config;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * 知识图谱构建与检索配置。
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "rag.graph")
public class GraphProperties implements InitializingBean {

    /**
     * none：不注册 LightRAG 读写能力；lightrag：启用知识图谱。
     */
    private String type = "none";

    private LightRag lightrag = new LightRag();

    public boolean isLightRagEnabled() {
        return "lightrag".equalsIgnoreCase(type);
    }

    @Override
    public void afterPropertiesSet() {
        if (!"none".equalsIgnoreCase(type) && !"lightrag".equalsIgnoreCase(type)) {
            throw new IllegalStateException("rag.graph.type 仅支持 none 或 lightrag");
        }
        if (!StringUtils.hasText(lightrag.getBaseUrl())) {
            throw new IllegalStateException("rag.graph.lightrag.base-url 不能为空");
        }
        String mode = lightrag.getQueryMode();
        if (!StringUtils.hasText(mode)
                || !java.util.Set.of("local", "global", "hybrid", "naive", "mix")
                .contains(mode.toLowerCase())) {
            throw new IllegalStateException(
                    "rag.graph.lightrag.query-mode 仅支持 local/global/hybrid/naive/mix");
        }
        if (lightrag.getTimeoutSeconds() <= 0) {
            throw new IllegalStateException("rag.graph.lightrag.timeout-seconds 必须大于 0");
        }
        if (lightrag.getDocumentPageSize() < 10 || lightrag.getDocumentPageSize() > 200) {
            throw new IllegalStateException(
                    "rag.graph.lightrag.document-page-size 必须在 10 到 200 之间");
        }
    }

    @Data
    public static class LightRag {

        private String baseUrl = "http://127.0.0.1:9621";

        /**
         * 对应 LightRAG 的 X-API-Key，本地未启用鉴权时保持为空。
         */
        private String apiKey = "";

        /**
         * hybrid 只返回图结构相关证据，避免 LightRAG 自带的向量召回与 pgvector 通道重复。
         */
        private String queryMode = "hybrid";

        private int timeoutSeconds = 30;

        private int documentPageSize = 200;
    }
}
