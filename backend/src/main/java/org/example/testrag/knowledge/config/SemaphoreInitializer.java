package org.example.testrag.knowledge.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RPermitExpirableSemaphore;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * 文档上传信号量初始化器
 * <p>启动期把信号量许可数设为配置值，超时未归还的许可自动释放（防宕机占用）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SemaphoreInitializer {

    private final RedissonClient redissonClient;
    private final RagSemaphoreProperties semaphoreProperties;

    @PostConstruct
    public void documentUploadSemaphoreInitialize() {
        RagSemaphoreProperties.PermitExpirableConfig config = semaphoreProperties.getDocumentUpload();
        if (config == null) {
            log.warn("rag.semaphore.document-upload 未配置，跳过文档上传信号量初始化");
            return;
        }
        RPermitExpirableSemaphore semaphore = redissonClient.getPermitExpirableSemaphore(config.getName());
        semaphore.setPermits(config.getMaxConcurrent());
        log.info("Initialized document upload semaphore: name={}, maxConcurrent={}",
                config.getName(), config.getMaxConcurrent());
    }
}
