package org.example.testrag.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.rag.core.vector.VectorStoreService;
import org.example.testrag.rag.core.vector.decorator.GraphSyncingVectorStoreService;
import org.example.testrag.rag.infra.graph.LightRagClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * 图谱启用时自动包裹所有向量存储调用点，无需逐个修改业务服务。
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class GraphSyncVectorStorePostProcessor implements BeanPostProcessor {

    private final ObjectProvider<LightRagClient> lightRagClientProvider;

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof VectorStoreService vectorStoreService
                && !(bean instanceof GraphSyncingVectorStoreService)) {
            LightRagClient client = lightRagClientProvider.getIfAvailable();
            if (client != null) {
                log.info("知识图谱已启用，向量写入将同步到 LightRAG，bean={}", beanName);
                return new GraphSyncingVectorStoreService(vectorStoreService, client);
            }
        }
        return bean;
    }
}
