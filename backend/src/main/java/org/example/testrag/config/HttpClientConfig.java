package org.example.testrag.config;

import okhttp3.OkHttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * HTTP 客户端配置：同步 OkHttpClient（MinerU SaaS / VLM 调用共用）
 * <p>
 * 调用链均为外部 SaaS，超时必须显式设置：MinerU 下载 zip、VLM 图生文都可能耗数十秒
 */
@Configuration
public class HttpClientConfig {

    /**
     * 同步客户端，供外部 SaaS 调用使用（@Qualifier("syncHttpClient") 注入）
     */
    @Bean("syncHttpClient")
    public OkHttpClient syncHttpClient() {
        return new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(15))
                .readTimeout(Duration.ofSeconds(120))
                .writeTimeout(Duration.ofSeconds(120))
                .callTimeout(Duration.ofSeconds(300))
                .build();
    }
}
