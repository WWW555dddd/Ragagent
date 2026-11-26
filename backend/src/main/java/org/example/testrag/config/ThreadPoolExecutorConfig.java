package org.example.testrag.config;

import cn.hutool.core.thread.ThreadFactoryBuilder;
import com.alibaba.ttl.threadpool.TtlExecutors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 线程池执行器配置类
 * 为系统中不同的业务场景配置独立的线程池，提高并发处理能力
 */
@Configuration
public class ThreadPoolExecutorConfig {

    /**
     * CPU核心数，用于动态计算线程池大小
     */
    public static final int CPU_COUNT = Runtime.getRuntime().availableProcessors();

    /**
     * 知识库文档分块线程池
     */
    @Bean
    public Executor knowledgeChunkExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                Math.max(2, CPU_COUNT >> 1),
                Math.max(4, CPU_COUNT),
                60,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(200),
                ThreadFactoryBuilder.create()
                        .setNamePrefix("kb_chunk_executor_")
                        .build(),
                new ThreadPoolExecutor.AbortPolicy()
        );
        return TtlExecutors.getTtlExecutor(executor);
    }

    /**
     * 子问题意图分类并行执行器。
     */
    @Bean("intentClassificationExecutor")
    public Executor intentClassificationExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                2,
                Math.max(4, Math.min(16, CPU_COUNT * 2)),
                60,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(100),
                ThreadFactoryBuilder.create()
                        .setNamePrefix("intent_classification_")
                        .build(),
                new ThreadPoolExecutor.AbortPolicy()
        );
        return TtlExecutors.getTtlExecutor(executor);
    }

    /**
     * 向量、BM25 与知识图谱三路召回并行执行器。
     */
    @Bean("retrievalChannelExecutor")
    public Executor retrievalChannelExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                3,
                Math.max(6, Math.min(24, CPU_COUNT * 2)),
                60,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(300),
                ThreadFactoryBuilder.create()
                        .setNamePrefix("retrieval_channel_")
                        .build(),
                new ThreadPoolExecutor.AbortPolicy()
        );
        return TtlExecutors.getTtlExecutor(executor);
    }
}
