package org.example.testrag.core.parser.mineru;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * MinerU SaaS 配置
 * <p>
 * 配置项绑定到 application.yaml 的 {@code mineru.*} 节
 */
@Configuration
@ConfigurationProperties("mineru")
@Data
public class MinerUProperties implements InitializingBean {

    /**
     * MinerU SaaS API 根地址，默认 https://mineru.net/api/v4
     */
    private String apiUrl = "https://mineru.net/api/v4";

    /**
     * API token，从环境变量 MINERU_API_KEY 注入
     */
    private String apiKey;

    /**
     * 内部轮询间隔(秒)默认 5
     */
    private int pollIntervalSeconds = 5;

    /**
     * 单任务超时(秒)默认 300
     */
    private int timeoutSeconds = 300;

    /**
     * 是否提取表格，默认 true
     */
    private boolean enableTable = true;

    /**
     * 是否提取公式，默认 true
     */
    private boolean enableFormula = true;

    /**
     * 是否强制 OCR，默认 false(原生文本 PDF 不需要)
     * <p>
     * 字段名不带 {@code is} 前缀:Lombok 对 boolean 字段会自动加 {@code is} 前缀生成
     * getter {@link #isOcr()}，setter 为 {@link #setOcr(boolean)};
     * Spring {@code @ConfigurationProperties} 据 setter 名识别属性为 {@code ocr}，
     * 故 yaml 必须写 {@code mineru.ocr: false} 而非 {@code is-ocr}
     */
    private boolean ocr = false;

    /**
     * 语言代码，遵循 MinerU(PaddleOCR)规范，默认 ch(中英文)
     */
    private String language = "ch";

    /**
     * 全局 outstanding 任务上限，防止打爆 SaaS，默认 16
     */
    private int concurrencyLimit = 16;

    /**
     * MinerU 解析分布式信号量名称
     */
    private String semaphoreName = "testrag:mineru:parse";

    /**
     * 获取 MinerU 解析许可最大等待时间（秒）
     */
    private int maxWaitSeconds = 30;

    /**
     * MinerU 解析许可自动释放时间（秒），需大于 timeoutSeconds
     */
    private int leaseSeconds = 900;

    @Override
    public void afterPropertiesSet() {
        if (!StringUtils.hasText(apiUrl)) {
            throw new IllegalStateException("mineru.api-url 不能为空");
        }
        if (pollIntervalSeconds <= 0) {
            throw new IllegalStateException("mineru.poll-interval-seconds 必须大于 0");
        }
        if (timeoutSeconds <= 0) {
            throw new IllegalStateException("mineru.timeout-seconds 必须大于 0");
        }
        if (concurrencyLimit <= 0) {
            throw new IllegalStateException("mineru.concurrency-limit 必须大于 0");
        }
        if (!StringUtils.hasText(semaphoreName)) {
            throw new IllegalStateException("mineru.semaphore-name 不能为空");
        }
        if (maxWaitSeconds < 0) {
            throw new IllegalStateException("mineru.max-wait-seconds 不能小于 0");
        }
        if (leaseSeconds <= timeoutSeconds) {
            throw new IllegalStateException("mineru.lease-seconds 必须大于 mineru.timeout-seconds");
        }
    }
}
