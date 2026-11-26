# 阶段 6.1 — Part 3：MinerU SaaS 解析器 + 图片解析器 + VLM 客户端（完整源码）

> 前置：Part 1（spec §5，6.1a 框架）+ Part 2（6.1b/6.1c 文本与 Excel）已落地。
>
> 本文件 = **6.1d（MinerU 9 文件）+ 6.1e（图片解析器 + SiliconFlow VLM 真实现）+ 相关 config**。
> 全部按 testrag 包名（`org.example.testrag.*`）、异常复用 `common.convention.exception.*`、已删 License 头。
>
> 决策（用户已确认）：
> - **MinerU 全量复刻**（需 `MINERU_API_KEY`；未配 key 时仅运行期报错，不影响启动）；
> - **图片解析器接 SiliconFlow VL 模型**（复用现有 `ai.providers.siliconflow` 配置，真实现，非桩）。
>
> 额外依赖（相对 spec §3 新增，因 testrag 缺失）：
> - `config/HttpClientConfig.java` —— 提供 `@Bean("syncHttpClient") OkHttpClient`（MinerU / VLM 共用；testrag 原本没有）
> - `config/AiProviderProperties.java` —— 绑定 `ai.providers.siliconflow`
> - `config/AiVlmProperties.java` —— 绑定 `ai.vlm`（VL 模型名）
> - `rag/infra/vlm/VlmService.java` —— VLM 接口（新增）
> - `rag/infra/vlm/SiliconFlowVlmService.java` —— SiliconFlow VL 实现（真实现）

---

## 6.1-infra-1 `config/HttpClientConfig.java`

```java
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
```

---

## 6.1-infra-2 `config/AiProviderProperties.java`

```java
package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * AI 提供方配置（application.yml 中 ai.providers 段）
 * <p>
 * 每个提供方一个 URL + api-key + 端点路径；chat / embedding / vlm 均复用同一提供方凭证
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ai.providers")
public class AiProviderProperties {

    /**
     * SiliconFlow 提供方
     */
    private Provider siliconflow;

    @Data
    public static class Provider {

        /**
         * 提供方根地址，如 https://api.siliconflow.cn
         */
        private String url;

        /**
         * API key
         */
        private String apiKey;

        /**
         * 端点路径
         */
        private Endpoints endpoints;

        @Data
        public static class Endpoints {

            /**
             * 对话补全端点（VL 模型走同一端点），如 /v1/chat/completions
             */
            private String chat;

            /**
             * 向量化端点，如 /v1/embeddings
             */
            private String embedding;
        }
    }
}
```

---

## 6.1-infra-3 `config/AiVlmProperties.java`

```java
package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 视觉大模型（VLM）配置（application.yml 中 ai.vlm 段）
 * <p>
 * 仅用于知识库入库期的「图生文」；提供方凭证复用 ai.providers.siliconflow
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ai.vlm")
public class AiVlmProperties {

    /**
     * VL 模型名，SiliconFlow 侧的真实模型标识，如 Qwen/Qwen2.5-VL-32B-Instruct
     */
    private String model = "Qwen/Qwen2.5-VL-32B-Instruct";
}
```

---

## 6.1e-1 `rag/infra/vlm/VlmService.java`

```java
package org.example.testrag.rag.infra.vlm;

/**
 * 视觉大模型（VLM）访问接口
 * <p>
 * 与 LLMService / EmbeddingService 同级的模型能力；当前唯一用途是知识库入库期的「图生文」：
 * 把图片转成可检索的中文描述 + 图中文字 OCR；下游问答仍为纯文本模型，VLM 只在写入侧调用
 */
public interface VlmService {

    /**
     * 图生文：输入图片字节，返回模型生成的文本（中文描述 + 图中文字）
     * <p>
     * 失败直接抛 {@code ServiceException}，不做兜底降级
     *
     * @param imageBytes      图片二进制
     * @param mime            图片 MIME，如 image/png、image/jpeg
     * @param prompt          引导提示词
     * @param maxOutputTokens 输出 token 上限，可空（控成本）
     * @return 模型返回的描述文本
     */
    String describeImage(byte[] imageBytes, String mime, String prompt, Integer maxOutputTokens);
}
```

---

## 6.1e-2 `rag/infra/vlm/SiliconFlowVlmService.java`

> 说明：这一层是 testrag 为「接 SiliconFlow VL 模型」新写的适配实现（蓝本对应 `infra-ai` 的
> `RoutingVlmService`，但蓝本走多提供方路由 + 模型选择器，testrag 当前只有 SiliconFlow 一家，
> 故按 OpenAI 多模态协议直连其 `/v1/chat/completions`，请求体构造与蓝本一致：`content` 为
> `[{type:text},{type:image_url, image_url:{url: data:...;base64,...}}]`）。

```java
package org.example.testrag.rag.infra.vlm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.config.AiProviderProperties;
import org.example.testrag.config.AiVlmProperties;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Base64;

/**
 * SiliconFlow VLM 实现：OpenAI 兼容多模态协议，图片以 base64 data URL 内联
 * <p>
 * 入库期单次同步调用，无 fallback；提供方凭证复用 {@code ai.providers.siliconflow}
 */
@Slf4j
@Service
public class SiliconFlowVlmService implements VlmService {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final AiProviderProperties providerProperties;
    private final AiVlmProperties vlmProperties;

    public SiliconFlowVlmService(@Qualifier("syncHttpClient") OkHttpClient httpClient,
                                 ObjectMapper objectMapper,
                                 AiProviderProperties providerProperties,
                                 AiVlmProperties vlmProperties) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.providerProperties = providerProperties;
        this.vlmProperties = vlmProperties;
    }

    @Override
    public String describeImage(byte[] imageBytes, String mime, String prompt, Integer maxOutputTokens) {
        if (imageBytes == null || imageBytes.length == 0) {
            throw new ServiceException("VLM 图生文输入图片字节为空");
        }
        AiProviderProperties.Provider provider = providerProperties.getSiliconflow();
        if (provider == null || provider.getApiKey() == null || provider.getApiKey().isBlank()) {
            throw new ServiceException("VLM 未配置：请检查 ai.providers.siliconflow.api-key");
        }

        String url = provider.getUrl()
                + (provider.getEndpoints() == null || provider.getEndpoints().getChat() == null
                ? "/v1/chat/completions" : provider.getEndpoints().getChat());
        ObjectNode body = buildMultimodalBody(prompt, imageBytes, mime, maxOutputTokens);

        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + provider.getApiKey())
                .post(RequestBody.create(body.toString(), JSON_MEDIA))
                .build();

        JsonNode root;
        try (Response response = httpClient.newCall(request).execute()) {
            String respBody = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                log.warn("VLM 请求失败: status={}, body={}", response.code(), respBody);
                throw new ServiceException("VLM 请求失败: HTTP " + response.code() + " body=" + respBody);
            }
            try {
                root = objectMapper.readTree(respBody);
            } catch (IOException e) {
                throw new ServiceException("VLM 响应非 JSON: " + respBody);
            }
        } catch (IOException e) {
            throw new ServiceException("VLM 请求网络异常: " + e.getMessage());
        }

        return extractContent(root);
    }

    /**
     * 构造多模态请求体：content 为数组，图片以 base64 data url 内联
     */
    private ObjectNode buildMultimodalBody(String prompt, byte[] image, String mime, Integer maxOutputTokens) {
        String effectiveMime = (mime == null || mime.isBlank()) ? "image/png" : mime;
        String dataUrl = "data:" + effectiveMime + ";base64," + Base64.getEncoder().encodeToString(image);

        ObjectNode textPart = objectMapper.createObjectNode();
        textPart.put("type", "text");
        textPart.put("text", prompt);

        ObjectNode imageUrl = objectMapper.createObjectNode();
        imageUrl.put("url", dataUrl);
        ObjectNode imagePart = objectMapper.createObjectNode();
        imagePart.put("type", "image_url");
        imagePart.set("image_url", imageUrl);

        ArrayNode content = objectMapper.createArrayNode();
        content.add(textPart);
        content.add(imagePart);

        ObjectNode userMsg = objectMapper.createObjectNode();
        userMsg.put("role", "user");
        userMsg.set("content", content);

        ArrayNode messages = objectMapper.createArrayNode();
        messages.add(userMsg);

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", vlmProperties.getModel());
        body.set("messages", messages);
        if (maxOutputTokens != null && maxOutputTokens > 0) {
            body.put("max_tokens", maxOutputTokens);
        }
        return body;
    }

    /**
     * 抽取 OpenAI 兼容响应的 choices[0].message.content
     */
    private String extractContent(JsonNode root) {
        JsonNode choices = root == null ? null : root.get("choices");
        if (choices == null || !choices.isArray() || choices.isEmpty()) {
            throw new ServiceException("VLM 响应缺少 choices: " + root);
        }
        JsonNode content = choices.get(0).path("message").path("content");
        return content.isMissingNode() || content.isNull() ? "" : content.asText("");
    }
}
```

---

## 6.1d-1 `core/parser/mineru/BatchSubmitRequest.java`

```java
package org.example.testrag.core.parser.mineru;

/**
 * MinerU 申请上传链接的请求体(精简版,单文件)
 * <p>
 * 走 MinerU 官方"本地文件批量上传解析":只提交文件元信息,不带 url
 * 真实请求 JSON 由 {@link MinerUClient#requestUpload} 内部构造,字段名按 MinerU 官方:
 * <pre>
 * {
 *   "enable_formula": true,
 *   "enable_table":   true,
 *   "language":       "ch",
 *   "files": [
 *     {
 *       "name":     "xxx.pdf",
 *       "is_ocr":   false,
 *       "data_id":  "doc-uuid"
 *     }
 *   ]
 * }
 * </pre>
 *
 * @param fileName      文件名,必须带正确扩展名,MinerU 靠它识别格式
 * @param dataId        调用方业务标识,从 {@link MinerUStatus} 回看
 * @param isOcr         是否强制 OCR
 * @param enableTable   是否提取表格
 * @param enableFormula 是否提取公式
 * @param language      语言代码,遵循 MinerU(PaddleOCR)规范,如 ch / en / chinese_cht
 */
public record BatchSubmitRequest(
        String fileName,
        String dataId,
        boolean isOcr,
        boolean enableTable,
        boolean enableFormula,
        String language
) {
}
```

---

## 6.1d-2 `core/parser/mineru/BatchUploadTicket.java`

```java
package org.example.testrag.core.parser.mineru;

/**
 * MinerU 申请上传链接接口的返回凭证(单文件)
 * <p>
 * {@link MinerUClient#requestUpload} 返回:batchId 用于后续轮询,
 * uploadUrl 是 MinerU OSS 的预签名 PUT 链接(24h 有效),把文件字节直接 PUT 上去即可
 *
 * @param batchId   MinerU 分配的 batch_id,轮询/下载凭据
 * @param uploadUrl 文件上传目标 URL,PUT 原始字节,无须鉴权头
 */
public record BatchUploadTicket(
        String batchId,
        String uploadUrl
) {
}
```

---

## 6.1d-3 `core/parser/mineru/MinerUStatus.java`

```java
package org.example.testrag.core.parser.mineru;

/**
 * MinerU 任务状态快照
 *
 * @param state        当前状态
 * @param zipUrl       结果 zip 下载 URL,仅 {@link MinerUTaskState#DONE} 时非空
 * @param errorMessage 失败原因,仅 {@link MinerUTaskState#FAILED} 时非空
 */
public record MinerUStatus(
        MinerUTaskState state,
        String zipUrl,
        String errorMessage
) {

    public boolean completed() {
        return state == MinerUTaskState.DONE;
    }

    public boolean failed() {
        return state == MinerUTaskState.FAILED;
    }
}
```

---

## 6.1d-4 `core/parser/mineru/MinerUTaskState.java`

```java
package org.example.testrag.core.parser.mineru;

/**
 * MinerU 任务状态
 * <p>
 * 与 MinerU SaaS 返回的 {@code state} 字段映射:
 * <ul>
 *   <li>{@code waiting-file / pending / running / converting} → {@link #RUNNING}</li>
 *   <li>{@code done} → {@link #DONE}</li>
 *   <li>{@code failed} → {@link #FAILED}</li>
 *   <li>无法识别的状态 → {@link #UNKNOWN}(视为 running 继续轮询)</li>
 * </ul>
 */
public enum MinerUTaskState {
    RUNNING,
    DONE,
    FAILED,
    UNKNOWN;

    /**
     * 从 MinerU 字段值映射到枚举
     */
    public static MinerUTaskState parse(String raw) {
        if (raw == null) {
            return UNKNOWN;
        }
        return switch (raw.toLowerCase()) {
            case "done", "success", "succeeded", "completed" -> DONE;
            case "failed", "fail", "error" -> FAILED;
            case "waiting-file", "pending", "running", "converting", "queueing", "queue" -> RUNNING;
            default -> UNKNOWN;
        };
    }
}
```

---

## 6.1d-5 `core/parser/mineru/MinerUProperties.java`

```java
package org.example.testrag.core.parser.mineru;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * MinerU SaaS 配置
 * <p>
 * 配置项绑定到 application.yaml 的 {@code mineru.*} 节
 */
@Configuration
@ConfigurationProperties("mineru")
@Data
public class MinerUProperties {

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
}
```

---

## 6.1d-6 `core/parser/mineru/MinerUClient.java`

```java
package org.example.testrag.core.parser.mineru;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.example.testrag.common.convention.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * MinerU SaaS HTTP 客户端
 * <p>
 * 提供四个核心方法(走"本地文件批量上传解析"链路):
 * <ul>
 *   <li>{@link #requestUpload} 申请上传链接,返回 batch_id + 上传 URL</li>
 *   <li>{@link #uploadFile} 把文件字节 PUT 上传到 MinerU OSS</li>
 *   <li>{@link #queryResult} 查询任务状态(轮询用)</li>
 *   <li>{@link #downloadZip} 下载结果 zip 字节流</li>
 * </ul>
 * <p>
 * 鉴权:HTTP header {@code Authorization: Bearer <api-key>}(上传/下载用预签名 URL,无须鉴权头)
 * 响应解析:用 {@link JsonNode} 兼容 MinerU 字段细节变化,只读关心的字段
 */
@Slf4j
@Component
public class MinerUClient {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final MinerUProperties properties;

    public MinerUClient(@Qualifier("syncHttpClient") OkHttpClient httpClient,
                        ObjectMapper objectMapper,
                        MinerUProperties properties) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * 申请上传链接(本地文件批量上传解析的第一步)
     * <p>
     * 只提交文件元信息(不带 url),MinerU 返回 batch_id 与预签名上传 URL
     * 拿到 URL 后须调 {@link #uploadFile} 把文件字节 PUT 上去,MinerU 才会自动提交解析
     *
     * @param request 单文件解析请求
     * @return 含 batch_id + 上传 URL 的凭证
     * @throws ServiceException 网络异常 / api-key 缺失 / SaaS 返回错误 / 缺少上传 URL
     */
    public BatchUploadTicket requestUpload(BatchSubmitRequest request) {
        requireApiKey();

        ObjectNode body = objectMapper.createObjectNode();
        body.put("enable_formula", request.enableFormula());
        body.put("enable_table", request.enableTable());
        body.put("language", request.language() == null ? "ch" : request.language());

        ArrayNode files = body.putArray("files");
        ObjectNode file = files.addObject();
        if (request.fileName() != null) {
            file.put("name", request.fileName());
        }
        file.put("is_ocr", request.isOcr());
        if (request.dataId() != null) {
            file.put("data_id", request.dataId());
        }

        String url = properties.getApiUrl() + "/file-urls/batch";
        Request httpRequest = newJsonPost(url, body.toString());

        JsonNode root = executeAndParse(httpRequest, "requestUpload");
        ensureSuccess(root, "requestUpload");

        JsonNode data = root.path("data");
        String batchId = data.path("batch_id").asText(null);
        if (batchId == null || batchId.isBlank()) {
            throw new ServiceException("MinerU requestUpload 返回缺少 batch_id, body=" + root);
        }

        JsonNode fileUrls = data.path("file_urls");
        if (!fileUrls.isArray() || fileUrls.isEmpty()) {
            throw new ServiceException("MinerU requestUpload 返回缺少 file_urls, body=" + root);
        }
        String uploadUrl = fileUrls.get(0).asText(null);
        if (uploadUrl == null || uploadUrl.isBlank()) {
            throw new ServiceException("MinerU requestUpload 返回的 file_urls[0] 为空, body=" + root);
        }

        log.info("MinerU 申请上传链接成功 batchId={} fileName={}", batchId, request.fileName());
        return new BatchUploadTicket(batchId, uploadUrl);
    }

    /**
     * 上传文件字节到 MinerU 预签名 URL(本地文件批量上传解析的第二步)
     * <p>
     * 注意:目标是 OSS 预签名 PUT 链接,按 MinerU 官方要求<b>不设 Content-Type、不带 Authorization</b>
     * 上传成功后 MinerU 自动探测并提交解析任务,随后即可 {@link #queryResult} 轮询
     *
     * @param uploadUrl {@link #requestUpload} 返回的上传 URL
     * @param content   文件原始字节
     * @throws ServiceException 网络异常 / 非 2xx 响应
     */
    public void uploadFile(String uploadUrl, byte[] content) {
        if (uploadUrl == null || uploadUrl.isBlank()) {
            throw new ServiceException("uploadUrl 不能为空");
        }
        if (content == null || content.length == 0) {
            throw new ServiceException("上传字节不能为空");
        }
        // 预签名 PUT:body 无 Content-Type(传 null),不加 Authorization
        Request httpRequest = new Request.Builder()
                .url(uploadUrl)
                .put(RequestBody.create(content, null))
                .build();
        try (Response response = httpClient.newCall(httpRequest).execute()) {
            if (!response.isSuccessful()) {
                String body = readBodySafe(response);
                throw new ServiceException("MinerU uploadFile 失败 code=" + response.code() + " body=" + body);
            }
            log.info("MinerU 文件上传成功 size={} url={}", content.length, uploadUrl);
        } catch (IOException e) {
            throw new ServiceException("MinerU uploadFile 网络异常: " + e.getMessage());
        }
    }

    /**
     * 查询任务状态
     */
    public MinerUStatus queryResult(String batchId) {
        requireApiKey();
        if (batchId == null || batchId.isBlank()) {
            throw new ServiceException("batchId 不能为空");
        }

        // MinerU v4 按 batch_id 查询结果:batch_id 是路径段(/extract-results/batch/{batch_id}),不是查询参数
        String url = properties.getApiUrl() + "/extract-results/batch/" + batchId;
        Request httpRequest = newGet(url);

        JsonNode root = executeAndParse(httpRequest, "queryResult");
        ensureSuccess(root, "queryResult");

        JsonNode data = root.path("data");
        JsonNode extractResult = data.path("extract_result");
        if (!extractResult.isArray() || extractResult.isEmpty()) {
            // 任务可能仍在排队,暂无 extract_result
            return new MinerUStatus(MinerUTaskState.RUNNING, null, null);
        }

        // 单文件提交,只取第一个
        JsonNode item = extractResult.get(0);
        String stateRaw = item.path("state").asText(null);
        MinerUTaskState state = MinerUTaskState.parse(stateRaw);
        String zipUrl = item.path("full_zip_url").asText(null);
        String errMsg = item.path("err_msg").asText(null);

        return new MinerUStatus(state, zipUrl, errMsg);
    }

    /**
     * 下载结果 zip 字节流
     * <p>
     * 注意:此 URL 通常是一次性预签名 URL,有时效;拿到 MinerUStatus.zipUrl 后立即下载
     */
    public byte[] downloadZip(String zipUrl) {
        if (zipUrl == null || zipUrl.isBlank()) {
            throw new ServiceException("zipUrl 不能为空");
        }
        Request httpRequest = new Request.Builder().url(zipUrl).get().build();
        try (Response response = httpClient.newCall(httpRequest).execute()) {
            if (!response.isSuccessful()) {
                String body = readBodySafe(response);
                throw new ServiceException("MinerU downloadZip 失败 code=" + response.code() + " body=" + body);
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new ServiceException("MinerU downloadZip 响应体为空");
            }
            return body.bytes();
        } catch (IOException e) {
            throw new ServiceException("MinerU downloadZip 网络异常: " + e.getMessage());
        }
    }

    // ============== private helpers ==============

    private void requireApiKey() {
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            throw new ServiceException("MinerU api-key 未配置,请设置环境变量 MINERU_API_KEY");
        }
    }

    private Request newJsonPost(String url, String jsonBody) {
        return new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + properties.getApiKey())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(jsonBody, JSON_MEDIA))
                .build();
    }

    private Request newGet(String url) {
        return new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + properties.getApiKey())
                .get()
                .build();
    }

    private JsonNode executeAndParse(Request request, String opName) {
        try (Response response = httpClient.newCall(request).execute()) {
            String body = readBodySafe(response);
            if (!response.isSuccessful()) {
                throw new ServiceException(String.format(
                        "MinerU %s HTTP 异常 code=%d, body=%s", opName, response.code(), body));
            }
            try {
                return objectMapper.readTree(body);
            } catch (IOException e) {
                throw new ServiceException("MinerU " + opName + " 响应非 JSON: " + body);
            }
        } catch (IOException e) {
            throw new ServiceException("MinerU " + opName + " 网络异常: " + e.getMessage());
        }
    }

    /**
     * 检查 MinerU 业务码,非 0 抛错
     * <p>
     * MinerU 标准响应格式 {@code {"code":0,"msg":"ok","data":{...}}}
     */
    private void ensureSuccess(JsonNode root, String opName) {
        int code = root.path("code").asInt(-1);
        if (code != 0) {
            String msg = root.path("msg").asText("unknown");
            throw new ServiceException(String.format(
                    "MinerU %s 业务异常 code=%d msg=%s", opName, code, msg));
        }
    }

    private String readBodySafe(Response response) {
        try {
            ResponseBody body = response.body();
            return body == null ? "" : body.string();
        } catch (IOException e) {
            return "";
        }
    }
}
```

---

## 6.1d-7 `core/parser/mineru/MinerUPollingExecutor.java`

```java
package org.example.testrag.core.parser.mineru;

import org.example.testrag.common.convention.exception.ServiceException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * MinerU 共享轮询调度器：把 HTTP 轮询从业务消费者线程剥离到独立调度池
 * <p>
 * 消费者线程仍阻塞在 await 上，只是轮询动作交给 {@link #SCHEDULER_THREADS} 个共享调度线程执行，
 * 数百个 outstanding 任务共用；全局 outstanding 并发由 {@link MinerUDocumentParser} 的分布式信号量控制
 */
@Slf4j
@Component
public class MinerUPollingExecutor {

    private static final int SCHEDULER_THREADS = 4;
    private static final long SHUTDOWN_AWAIT_SECONDS = 10;

    private final MinerUClient client;
    private final MinerUProperties properties;

    private ScheduledExecutorService scheduler;

    public MinerUPollingExecutor(MinerUClient client, MinerUProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    @PostConstruct
    void init() {
        this.scheduler = Executors.newScheduledThreadPool(SCHEDULER_THREADS, namedFactory());
        log.info("MinerUPollingExecutor 启动: schedulerThreads={}", SCHEDULER_THREADS);
    }

    /**
     * 提交任务并阻塞 await 直到完成
     * <p>
     * 调用方业务线程在 {@code future.get()} 上阻塞,但不消耗任何 HTTP / sleep 资源
     *
     * @param batchId MinerU 分配的 batch_id
     * @param timeout 超时时长
     * @return CompletableFuture,完成时携带 DONE 状态的 MinerUStatus(含 zipUrl)
     */
    public CompletableFuture<MinerUStatus> submitAndAwait(String batchId, Duration timeout) {
        if (batchId == null || batchId.isBlank()) {
            CompletableFuture<MinerUStatus> failed = new CompletableFuture<>();
            failed.completeExceptionally(new ServiceException("batchId 不能为空"));
            return failed;
        }

        CompletableFuture<MinerUStatus> future = new CompletableFuture<>();
        Instant deadline = Instant.now().plus(timeout);

        ScheduledFuture<?>[] holder = new ScheduledFuture[1];
        Runnable poll = () -> doPoll(batchId, future, deadline, holder);

        // 最小间隔 100ms(生产配置 5s,这里宽松下限让测试场景能用短间隔)
        long intervalMs = Math.max(100L, properties.getPollIntervalSeconds() * 1000L);
        holder[0] = scheduler.scheduleAtFixedRate(poll, intervalMs, intervalMs, TimeUnit.MILLISECONDS);

        // future 完成时(无论成功失败)兜底取消调度任务
        future.whenComplete((status, throwable) -> {
            ScheduledFuture<?> task = holder[0];
            if (task != null) {
                task.cancel(false);
            }
        });

        return future;
    }

    private void doPoll(String batchId,
                        CompletableFuture<MinerUStatus> future,
                        Instant deadline,
                        ScheduledFuture<?>[] holder) {
        if (future.isDone()) {
            return;
        }
        try {
            MinerUStatus status = client.queryResult(batchId);
            if (status.completed()) {
                complete(future, status, holder);
            } else if (status.failed()) {
                completeExceptionally(future, new ServiceException(
                                "MinerU 任务失败 batchId=" + batchId + " err=" + status.errorMessage()), holder);
            } else if (Instant.now().isAfter(deadline)) {
                completeExceptionally(future,
                        new TimeoutException("MinerU 任务超时 batchId=" + batchId), holder);
            }
        } catch (Exception e) {
            // 瞬时网络错误不立即终止,等下一轮重试;超时由 deadline 检查兜底
            log.warn("MinerU 轮询临时异常 batchId={}: {}", batchId, e.getMessage());
            if (Instant.now().isAfter(deadline)) {
                completeExceptionally(future,
                        new ServiceException("MinerU 轮询持续失败到超时 batchId=" + batchId + ": " + e.getMessage()),
                        holder);
            }
        }
    }

    private void complete(CompletableFuture<MinerUStatus> future,
                          MinerUStatus status,
                          ScheduledFuture<?>[] holder) {
        if (future.complete(status)) {
            cancelPolling(holder);
        }
    }

    private void completeExceptionally(CompletableFuture<MinerUStatus> future,
                                       Throwable error,
                                       ScheduledFuture<?>[] holder) {
        if (future.completeExceptionally(error)) {
            cancelPolling(holder);
        }
    }

    private void cancelPolling(ScheduledFuture<?>[] holder) {
        ScheduledFuture<?> task = holder[0];
        if (task != null) {
            task.cancel(false);
        }
    }

    @PreDestroy
    void shutdown() {
        if (scheduler == null) {
            return;
        }
        log.info("MinerUPollingExecutor 优雅停机中，等待 active 任务最多 {}s", SHUTDOWN_AWAIT_SECONDS);
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(SHUTDOWN_AWAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("MinerUPollingExecutor 强制停机");
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            scheduler.shutdownNow();
        }
    }

    private static ThreadFactory namedFactory() {
        AtomicInteger seq = new AtomicInteger(1);
        return r -> {
            Thread t = new Thread(r, "minerU-poll-" + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
    }
}
```

---

## 6.1d-8 `core/parser/mineru/MinerUResultUnpacker.java`

```java
package org.example.testrag.core.parser.mineru;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.parser.image.ImageParseProperties;
import org.example.testrag.core.parser.model.AssetRef;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.CodeBlock;
import org.example.testrag.core.parser.model.HeadingBlock;
import org.example.testrag.core.parser.model.HtmlTableBlock;
import org.example.testrag.core.parser.model.ImageBlock;
import org.example.testrag.core.parser.model.ListBlock;
import org.example.testrag.core.parser.model.ParagraphBlock;
import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.core.parser.model.Provenance;
import org.example.testrag.rag.dto.StoredFileDTO;
import org.example.testrag.rag.infra.vlm.VlmService;
import org.example.testrag.rag.service.FileStorageService;
import lombok.extern.slf4j.Slf4j;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableBody;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.CustomBlock;
import org.commonmark.node.Document;
import org.commonmark.node.Emphasis;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * MinerU 结果解包器：zip 字节流 → ParsedDocument
 * <p>
 * zip 内是一份 markdown 加若干图片，图片先逐个上传资产桶换取公开 URL，再按 {zip 内路径 → URL} 映射
 * 改写 markdown AST 里的图片地址，其中段首图片提升为 {@link ImageBlock}；字节在手，顺带调 VLM
 * 生成描述，不然内嵌图的向量文本只剩一条 URL
 */
@Slf4j
@Component
public class MinerUResultUnpacker {

    private static final Parser MARKDOWN_PARSER = Parser.builder()
            .extensions(List.of(TablesExtension.create()))
            .build();

    private final FileStorageService fileStorageService;
    private final VlmService vlmService;
    private final ImageParseProperties imageParseProperties;

    public MinerUResultUnpacker(FileStorageService fileStorageService,
                                VlmService vlmService,
                                ImageParseProperties imageParseProperties) {
        this.fileStorageService = fileStorageService;
        this.vlmService = vlmService;
        this.imageParseProperties = imageParseProperties;
    }

    /**
     * 解包 zip 为 ParsedDocument，其中 ImageBlock 已带上公开 URL 的 AssetRef
     *
     * @param sourceFile 写入 Provenance.sourceFile 的来源标识
     * @param documentId 资产 key 命名用，落成 {@code assets/{documentId}/{uuid}.{ext}}
     */
    public ParsedDocument unpack(byte[] zipBytes, String sourceFile, String documentId) {
        if (zipBytes == null || zipBytes.length == 0) {
            throw new ServiceException("MinerU zip 字节为空");
        }

        ZipContents contents = readZip(zipBytes);
        if (contents.markdown == null) {
            throw new ServiceException("MinerU zip 中未找到 markdown 文件");
        }

        // 上传所有图片，得 {zip 内路径 → 公开 URL} 映射
        Map<String, String> imageUrlMap = uploadImages(contents.images, documentId);
        Map<String, String> imageDescriptionMap = describeImages(contents.images);

        // 解析 markdown 输出 Block 列表
        Provenance prov = Provenance.ofFile(sourceFile);
        Document doc = (Document) MARKDOWN_PARSER.parse(contents.markdown);
        UnpackVisitor visitor = new UnpackVisitor(prov, imageUrlMap, imageDescriptionMap);
        doc.accept(visitor);

        return ParsedDocument.of(visitor.getBlocks(), Map.of(
                "parser", "MinerU",
                "imagesUploaded", imageUrlMap.size(),
                "imagesDescribed", imageDescriptionMap.size(),
                "blocks", visitor.getBlocks().size()
        ));
    }

    /**
     * 单文件 zip 内容快照
     */
    private record ZipContents(String markdown, Map<String, byte[]> images) {
    }

    private ZipContents readZip(byte[] zipBytes) {
        String markdown = null;
        Map<String, byte[]> images = new HashMap<>();

        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                byte[] data = readAll(zin);

                if (name.toLowerCase(Locale.ROOT).endsWith(".md") && markdown == null) {
                    markdown = new String(data, StandardCharsets.UTF_8);
                } else if (isImage(name)) {
                    images.put(name, data);
                }
            }
        } catch (IOException e) {
            throw new ServiceException("MinerU zip 解压失败: " + e.getMessage());
        }
        return new ZipContents(markdown, images);
    }

    private static byte[] readAll(ZipInputStream zin) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = zin.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static boolean isImage(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp");
    }

    /**
     * 上传所有图片到资产桶，返回 {zip 内路径 → 公开访问 URL}
     */
    private Map<String, String> uploadImages(Map<String, byte[]> images, String documentId) {
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, byte[]> e : images.entrySet()) {
            String zipPath = e.getKey();
            byte[] data = e.getValue();
            String ext = extractExt(zipPath);
            String filename = "assets/" + documentId + "/" + UUID.randomUUID() + "." + ext;
            String mime = inferMime(ext);
            try {
                StoredFileDTO stored = fileStorageService.uploadAsset(data, filename, mime);
                // 转成浏览器可直连的公开 URL（资产桶已开公共读），固化进 markdown 图片链接入库
                String publicUrl = fileStorageService.getPublicUrl(stored.getUrl());
                result.put(zipPath, publicUrl);
            } catch (Exception ex) {
                log.error("MinerU 图片上传失败 zipPath={}", zipPath, ex);
                throw new ServiceException("MinerU 图片上传失败 " + zipPath + ": " + ex.getMessage());
            }
        }
        return result;
    }

    /**
     * 逐张图生文，键与 {@code imageUrlMap} 同为 zip 内路径
     * <p>
     * 单张失败只记日志不中断，一张插图召不回来远好过整篇文档入库失败；串行调用，多图文档解析会明显变慢，
     * 但 MinerU 云端解析本就以分钟计
     */
    private Map<String, String> describeImages(Map<String, byte[]> images) {
        if (!imageParseProperties.isEmbeddedDescribeEnabled() || images.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, byte[]> e : images.entrySet()) {
            String zipPath = e.getKey();
            try {
                String description = vlmService.describeImage(e.getValue(), inferMime(extractExt(zipPath)),
                        imageParseProperties.getDescriptionPrompt(), imageParseProperties.getMaxOutputTokens());
                if (description != null && !description.isBlank()) {
                    result.put(zipPath, description.strip());
                }
            } catch (Exception ex) {
                log.warn("MinerU 内嵌图图生文失败，该图向量文本将只剩链接 zipPath={}", zipPath, ex);
            }
        }
        return result;
    }

    private static String extractExt(String path) {
        int idx = path.lastIndexOf('.');
        return idx >= 0 ? path.substring(idx + 1).toLowerCase(Locale.ROOT) : "bin";
    }

    private static String inferMime(String ext) {
        return switch (ext) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "gif" -> "image/gif";
            case "bmp" -> "image/bmp";
            default -> "application/octet-stream";
        };
    }

    // ===================== AST Visitor =====================

    /**
     * 遍历 markdown AST 输出 Block
     * <p>
     * 段首 Image 剥离出来提升为 {@link ImageBlock}、剩余内容另起 ParagraphBlock，行内 Image 留在 ParagraphBlock
     * 文本里，两者的链接都已替换成资产桶 URL
     */
    private static final class UnpackVisitor extends AbstractVisitor {

        private final Provenance provenance;
        private final Map<String, String> imageUrlMap;
        private final Map<String, String> imageDescriptionMap;
        private final List<Block> blocks = new ArrayList<>();

        UnpackVisitor(Provenance provenance, Map<String, String> imageUrlMap,
                      Map<String, String> imageDescriptionMap) {
            this.provenance = provenance;
            this.imageUrlMap = imageUrlMap;
            this.imageDescriptionMap = imageDescriptionMap;
        }

        List<Block> getBlocks() {
            return blocks;
        }

        @Override
        public void visit(Heading heading) {
            blocks.add(new HeadingBlock(
                    provenance,
                    heading.getLevel(),
                    extractInlineText(heading)
            ));
        }

        @Override
        public void visit(Paragraph paragraph) {
            if (paragraph.getParent() instanceof ListItem) {
                return;
            }

            Node rest = paragraph.getFirstChild();
            while (rest != null) {
                if (rest instanceof Image img) {
                    handleStandaloneImage(img);
                } else if (!isBlank(rest)) {
                    break;
                }
                rest = rest.getNext();
            }

            String text = extractInlineTextFrom(rest);
            if (!text.isEmpty()) {
                blocks.add(new ParagraphBlock(provenance, text));
            }
        }

        @Override
        public void visit(FencedCodeBlock codeBlock) {
            blocks.add(new CodeBlock(
                    provenance,
                    codeBlock.getInfo(),
                    stripTrailingNewline(codeBlock.getLiteral())
            ));
        }

        @Override
        public void visit(IndentedCodeBlock codeBlock) {
            blocks.add(new CodeBlock(
                    provenance,
                    null,
                    stripTrailingNewline(codeBlock.getLiteral())
            ));
        }

        @Override
        public void visit(BulletList bulletList) {
            blocks.add(buildListBlock(bulletList, false));
        }

        @Override
        public void visit(OrderedList orderedList) {
            blocks.add(buildListBlock(orderedList, true));
        }

        @Override
        public void visit(CustomBlock customBlock) {
            if (customBlock instanceof TableBlock tableBlock) {
                handleTable(tableBlock);
                return;
            }
            super.visit(customBlock);
        }

        /**
         * MinerU 的表格以原始 HTML 嵌在 markdown 里，被 commonmark 归为 HtmlBlock
         * <p>
         * 表格单拎出来：落成段落会被按字符硬切、断面停在标签中间，其余 HTML 仍走段落保底不丢内容
         */
        @Override
        public void visit(HtmlBlock htmlBlock) {
            String html = htmlBlock.getLiteral() == null ? "" : htmlBlock.getLiteral().strip();
            if (html.isEmpty()) {
                return;
            }
            blocks.add(html.regionMatches(true, 0, "<table", 0, 6)
                    ? new HtmlTableBlock(provenance, html)
                    : new ParagraphBlock(provenance, html));
        }

        private static boolean isBlank(Node node) {
            return node instanceof SoftLineBreak
                    || node instanceof HardLineBreak
                    || (node instanceof Text t && t.getLiteral().trim().isEmpty());
        }

        private void handleStandaloneImage(Image image) {
            String rawDest = image.getDestination();
            String zipPath = resolveZipPath(rawDest);
            String resolved = resolveImageUrl(rawDest);
            String caption = extractInlineText(image);

            AssetRef asset = new AssetRef(resolved, inferMimeFromUrl(resolved));
            blocks.add(new ImageBlock(
                    provenance,
                    asset, caption, caption,
                    zipPath == null ? null : imageDescriptionMap.get(zipPath)
            ));
        }

        private String resolveImageUrl(String rawDest) {
            String zipPath = resolveZipPath(rawDest);
            if (zipPath != null) {
                return imageUrlMap.get(zipPath);
            }
            return rawDest == null ? "" : rawDest;
        }

        /**
         * 把 markdown 里的图片地址还原成 zip 内路径，URL 与描述两张表共用这个键
         */
        private String resolveZipPath(String rawDest) {
            if (rawDest == null) {
                return null;
            }
            // 优先精确匹配
            if (imageUrlMap.containsKey(rawDest)) {
                return rawDest;
            }
            // 模糊匹配：MinerU markdown 里可能写 ./images/xxx，也可能写 images/xxx
            String norm = rawDest.replaceFirst("^\\./", "");
            if (imageUrlMap.containsKey(norm)) {
                return norm;
            }
            // 用文件名匹配兜底
            int idx = norm.lastIndexOf('/');
            String fileName = idx >= 0 ? norm.substring(idx + 1) : norm;
            for (String key : imageUrlMap.keySet()) {
                if (key.endsWith("/" + fileName) || key.equals(fileName)) {
                    return key;
                }
            }
            return null;
        }

        private static String inferMimeFromUrl(String url) {
            String lower = url.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".png")) return "image/png";
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
            if (lower.endsWith(".webp")) return "image/webp";
            if (lower.endsWith(".gif")) return "image/gif";
            return "application/octet-stream";
        }

        private ListBlock buildListBlock(Node listNode, boolean ordered) {
            List<String> items = new ArrayList<>();
            Node child = listNode.getFirstChild();
            while (child != null) {
                if (child instanceof ListItem) {
                    items.add(extractInlineText(child).trim());
                }
                child = child.getNext();
            }
            return new ListBlock(provenance, ordered, items);
        }

        private void handleTable(TableBlock tableBlock) {
            List<String> headers = new ArrayList<>();
            List<List<String>> rows = new ArrayList<>();

            Node child = tableBlock.getFirstChild();
            while (child != null) {
                if (child instanceof TableHead head) {
                    Node hr = head.getFirstChild();
                    if (hr instanceof TableRow tr) {
                        headers.addAll(extractCellTexts(tr));
                    }
                } else if (child instanceof TableBody body) {
                    Node tr = body.getFirstChild();
                    while (tr != null) {
                        if (tr instanceof TableRow row) {
                            rows.add(extractCellTexts(row));
                        }
                        tr = tr.getNext();
                    }
                }
                child = child.getNext();
            }

            blocks.add(new org.example.testrag.core.parser.model.TableBlock(
                    provenance,
                    headers,
                    rows
            ));
        }

        private List<String> extractCellTexts(TableRow row) {
            List<String> cells = new ArrayList<>();
            Node cell = row.getFirstChild();
            while (cell != null) {
                if (cell instanceof TableCell tc) {
                    cells.add(extractInlineText(tc).trim());
                }
                cell = cell.getNext();
            }
            return cells;
        }

        private String extractInlineText(Node parent) {
            return extractInlineTextFrom(parent.getFirstChild());
        }

        /**
         * 从指定兄弟节点起拼接 inline 文本（供段首剥离图片后渲染剩余内容）
         */
        private String extractInlineTextFrom(Node start) {
            StringBuilder sb = new StringBuilder();
            Node node = start;
            while (node != null) {
                appendInline(sb, node);
                node = node.getNext();
            }
            return sb.toString();
        }

        private void appendInline(StringBuilder sb, Node node) {
            if (node instanceof Text t) {
                sb.append(t.getLiteral());
            } else if (node instanceof Code code) {
                sb.append('`').append(code.getLiteral()).append('`');
            } else if (node instanceof Link link) {
                String inner = extractInlineText(link);
                sb.append('[').append(inner).append("](").append(link.getDestination()).append(')');
            } else if (node instanceof Image img) {
                // 行内图片保留 ![alt](url) 形式，随段落文本一起入库
                String alt = extractInlineText(img);
                String resolved = resolveImageUrl(img.getDestination());
                sb.append("![").append(alt).append("](").append(resolved).append(')');
            } else if (node instanceof Emphasis || node instanceof StrongEmphasis) {
                sb.append(extractInlineText(node));
            } else if (node instanceof SoftLineBreak || node instanceof HardLineBreak) {
                sb.append('\n');
            } else if (node.getFirstChild() != null) {
                Node child = node.getFirstChild();
                while (child != null) {
                    appendInline(sb, child);
                    child = child.getNext();
                }
            }
        }

        private static String stripTrailingNewline(String s) {
            if (s == null) {
                return "";
            }
            return s.endsWith("\n") ? s.substring(0, s.length() - 1) : s;
        }
    }
}
```

---

## 6.1d-9 `core/parser/mineru/MinerUDocumentParser.java`

```java
package org.example.testrag.core.parser.mineru;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.parser.DocumentParser;
import org.example.testrag.core.parser.ParserType;
import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.knowledge.ingestion.ParseProfile;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RPermitExpirableSemaphore;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * MinerU 文档解析器（PDF / Word / PPT / Excel）：走官方「本地文件批量上传解析」，上传后轮询等结果
 * <p>
 * 本地上传链路不依赖任何公网可达的源文件 URL，适配内网部署；解析许可由 {@link RPermitExpirableSemaphore}
 * 跨实例发放，压住 MinerU 侧同时在跑的任务数，配置项见 {@link MinerUProperties}
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MinerUDocumentParser implements DocumentParser {

    /**
     * 版面解析类：PDF / Word / PPT 只有 MinerU 一条路，两个档位都由它承担
     */
    private static final Set<String> LAYOUT_MIME_TYPES = Set.of(
            "application/pdf",
            "application/x-pdf",
            "application/msword",
            "application/vnd.ms-word",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow"
    );

    /**
     * 表格类只在保真档认领：默认走 POI 快速 key-val，用户选保真档才付 MinerU 的成本
     */
    private static final Set<String> SPREADSHEET_MIME_TYPES = Set.of(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel"
    );

    /**
     * options 字段：文件名，写入 Provenance.sourceFile
     */
    public static final String OPT_SOURCE_FILE = "sourceFile";

    /**
     * options 字段：文档 ID，用于资产 key 命名，不传时自动生成 UUID
     */
    public static final String OPT_DOCUMENT_ID = "documentId";

    /**
     * ParsedDocument.metadata 字段：MinerU 分配的 batchId，排障时凭它去 MinerU 侧查任务
     */
    public static final String META_BATCH_ID = "minerU.batchId";

    /**
     * ParsedDocument.metadata 字段：zip 下载 URL
     */
    public static final String META_ZIP_URL = "minerU.zipUrl";

    private final MinerUClient minerUClient;
    private final MinerUPollingExecutor pollingExecutor;
    private final MinerUResultUnpacker resultUnpacker;
    private final MinerUProperties properties;
    private final RedissonClient redissonClient;

    @PostConstruct
    void initSemaphore() {
        RPermitExpirableSemaphore semaphore = redissonClient.getPermitExpirableSemaphore(properties.getSemaphoreName());
        semaphore.setPermits(properties.getConcurrencyLimit());
        log.info("MinerU 分布式解析限流初始化: semaphoreName={}, maxConcurrent={}",
                properties.getSemaphoreName(), properties.getConcurrencyLimit());
    }

    @Override
    public String getParserType() {
        return ParserType.MINERU.getType();
    }

    @Override
    public Map<ParseProfile, Set<String>> supportedMimeTypes() {
        return Map.of(
                ParseProfile.FAST, LAYOUT_MIME_TYPES,
                ParseProfile.FIDELITY, SPREADSHEET_MIME_TYPES
        );
    }

    @Override
    public ParsedDocument parseStructured(byte[] content, String mimeType, Map<String, Object> options) {
        if (content == null || content.length == 0) {
            throw new ServiceException("MinerU 解析输入字节为空");
        }

        String permitId = null;
        RPermitExpirableSemaphore semaphore = redissonClient.getPermitExpirableSemaphore(properties.getSemaphoreName());
        try {
            permitId = semaphore.tryAcquire(
                    properties.getMaxWaitSeconds(),
                    properties.getLeaseSeconds(),
                    TimeUnit.SECONDS
            );
            if (permitId == null) {
                throw new ServiceException("MinerU 解析任务过多，请稍后重试");
            }
            return doParseStructured(content, mimeType, options);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("MinerU 获取解析许可被中断");
        } finally {
            if (permitId != null) {
                boolean released = semaphore.tryRelease(permitId);
                if (!released) {
                    log.warn("MinerU parse permit already expired or released, permitId={}", permitId);
                }
            }
        }
    }

    private ParsedDocument doParseStructured(byte[] content, String mimeType, Map<String, Object> options) {
        String sourceFile = extractString(options, OPT_SOURCE_FILE, "");
        String documentId = extractString(options, OPT_DOCUMENT_ID, UUID.randomUUID().toString());
        String uploadName = resolveUploadName(sourceFile, mimeType, documentId);

        // 1. 申请上传链接，只提交元信息、不带 url
        BatchSubmitRequest request = buildSubmitRequest(uploadName, documentId);
        BatchUploadTicket ticket = minerUClient.requestUpload(request);

        // 2. 把源文件字节直接 PUT 上传到 MinerU OSS
        minerUClient.uploadFile(ticket.uploadUrl(), content);
        log.info("MinerU 源文件上传完毕 documentId={} batchId={}", documentId, ticket.batchId());

        // 3. 阻塞等待完成，上传动作本身就触发 MinerU 提交解析，无需再调提交接口
        MinerUStatus status;
        try {
            status = pollingExecutor
                    .submitAndAwait(ticket.batchId(), Duration.ofSeconds(properties.getTimeoutSeconds()))
                    .get(properties.getTimeoutSeconds() + 30, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new ServiceException("MinerU 等待超时(包含调度缓冲)batchId=" + ticket.batchId());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("MinerU 等待被中断 batchId=" + ticket.batchId());
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new ServiceException("MinerU 等待异常 batchId=" + ticket.batchId() + ": " + cause.getMessage());
        }

        // 4. 下载 zip
        byte[] zipBytes = minerUClient.downloadZip(status.zipUrl());

        // 5. 解包为 ParsedDocument
        ParsedDocument parsed = resultUnpacker.unpack(zipBytes, sourceFile, documentId);

        // 6. batchId + zipUrl 注入 metadata，供下游节点持久化后排障
        Map<String, Object> mergedMeta = new HashMap<>(parsed.metadata() == null ? Map.of() : parsed.metadata());
        mergedMeta.put(META_BATCH_ID, ticket.batchId());
        mergedMeta.put(META_ZIP_URL, status.zipUrl());
        mergedMeta.put("parser", getParserType());
        mergedMeta.put("mimeType", mimeType == null ? "" : mimeType);

        return ParsedDocument.of(parsed.blocks(), mergedMeta);
    }

    /**
     * 计算上传到 MinerU 的文件名，必须带扩展名，MinerU 靠它识别格式；缺原始文件名时按 mimeType 补全
     */
    private String resolveUploadName(String sourceFile, String mimeType, String documentId) {
        if (sourceFile != null && !sourceFile.isBlank()) {
            return sourceFile;
        }
        return "doc-" + documentId + extFromMime(mimeType);
    }

    private BatchSubmitRequest buildSubmitRequest(String fileName, String documentId) {
        return new BatchSubmitRequest(
                fileName,
                documentId,
                properties.isOcr(),
                properties.isEnableTable(),
                properties.isEnableFormula(),
                properties.getLanguage()
        );
    }

    private static String extFromMime(String mimeType) {
        if (mimeType == null) {
            return ".bin";
        }
        String lower = mimeType.toLowerCase(Locale.ROOT);
        if (lower.contains("pdf")) return ".pdf";
        if (lower.contains("wordprocessingml")) return ".docx";
        if (lower.contains("msword")) return ".doc";
        if (lower.contains("presentationml")) return ".pptx";
        if (lower.contains("powerpoint")) return ".ppt";
        if (lower.contains("spreadsheetml")) return ".xlsx";
        if (lower.contains("ms-excel") || lower.contains("excel")) return ".xls";
        return ".bin";
    }

    private static String extractString(Map<String, Object> options, String key, String defaultValue) {
        if (options == null) {
            return defaultValue;
        }
        Object v = options.get(key);
        return (v == null || v.toString().isBlank()) ? defaultValue : v.toString();
    }
}
```

---

## 6.1e-3 `core/parser/image/ImageParseProperties.java`

```java
package org.example.testrag.core.parser.image;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 图片解析配置（图生文）
 */
@Data
@Component
@ConfigurationProperties(prefix = "rag.image-parse")
public class ImageParseProperties {

    /**
     * 图生文引导提示词:要求 VLM 输出中文描述 + 图中文字 OCR
     */
    private String descriptionPrompt = "请用中文详细描述这张图片的内容；若图中包含文字，请逐字识别并完整列出（OCR）。"
            + "先给出整体内容描述，再用\"图中文字：\"另起一段列出识别到的所有文字。";

    /**
     * 描述输出 token 上限,控成本与 embedding 体量;<=0 表示不限制
     */
    private Integer maxOutputTokens = 1024;

    /**
     * 是否给文档内嵌图也做图生文
     * <p>
     * 关掉则内嵌图的向量文本回落成一条图片 URL，等于永远召回不到;开着的代价是每张图一次 VLM 调用
     */
    private boolean embeddedDescribeEnabled = true;
}
```

---

## 6.1e-4 `core/parser/image/ImageDocumentParser.java`

> 说明：与蓝本一致（SVG 栅格化 → VLM 图生文 → 上传资产桶 → `ImageBlock`）。
> 仅将 `VlmService` 指向 testrag 的 `org.example.testrag.rag.infra.vlm.VlmService`
> （由 `SiliconFlowVlmService` 提供真实现）。

```java
package org.example.testrag.core.parser.image;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.parser.DocumentParser;
import org.example.testrag.core.parser.ParserType;
import org.example.testrag.core.parser.model.AssetRef;
import org.example.testrag.core.parser.model.ImageBlock;
import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.core.parser.model.Provenance;
import org.example.testrag.knowledge.ingestion.ParseProfile;
import org.example.testrag.rag.dto.StoredFileDTO;
import org.example.testrag.rag.infra.vlm.VlmService;
import org.example.testrag.rag.service.FileStorageService;
import lombok.extern.slf4j.Slf4j;
import org.apache.batik.transcoder.TranscoderInput;
import org.apache.batik.transcoder.TranscoderOutput;
import org.apache.batik.transcoder.image.PNGTranscoder;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 图片文档解析器（PNG / JPG / SVG）：入库期用 VLM 把图片转成「中文描述 + 图中文字 OCR」，产出单个 {@link ImageBlock}
 * <p>
 * 独立上传的图片自身没有可检索文本，直接 embedding {@code ![](url)} 只是噪声、永远召回不到，故 description 进
 * embedding 负责召回，原图上传资产桶后由分块层的 ImageChunker 渲染为 {@code ![caption](url)}
 * 随答复展示；只认领精确 MIME 而不用 {@code image/*} 通配，未覆盖的格式显式报错
 */
@Slf4j
@Component
public class ImageDocumentParser implements DocumentParser {

    public static final String OPT_SOURCE_FILE = "sourceFile";
    public static final String OPT_DOCUMENT_ID = "documentId";

    private final VlmService vlmService;
    private final FileStorageService fileStorageService;
    private final ImageParseProperties properties;

    public ImageDocumentParser(VlmService vlmService,
                               FileStorageService fileStorageService,
                               ImageParseProperties properties) {
        this.vlmService = vlmService;
        this.fileStorageService = fileStorageService;
        this.properties = properties;
    }

    @Override
    public String getParserType() {
        return ParserType.IMAGE.getType();
    }

    @Override
    public Map<ParseProfile, Set<String>> supportedMimeTypes() {
        return Map.of(ParseProfile.FAST, Set.of(
                "image/png",
                "image/jpeg",
                "image/jpg",
                "image/svg+xml"
        ));
    }

    @Override
    public ParsedDocument parseStructured(byte[] content, String mimeType, Map<String, Object> options) {
        if (content == null || content.length == 0) {
            throw new ServiceException("图片解析输入字节为空");
        }
        String sourceFile = extract(options, OPT_SOURCE_FILE, "");
        String documentId = extract(options, OPT_DOCUMENT_ID, UUID.randomUUID().toString());

        // 0. SVG 归一化：矢量 XML 栅格化成 PNG，此后字节与 mime 与 PNG 路径完全一致
        if (mimeType != null && mimeType.toLowerCase(Locale.ROOT).equals("image/svg+xml")) {
            content = rasterizeSvg(content);
            mimeType = "image/png";
        }

        // 1. VLM 图生文：整段输出直接作描述，不解析任何分隔符，prompt 措辞可自由调整
        String description = vlmService.describeImage(
                content, mimeType, properties.getDescriptionPrompt(), properties.getMaxOutputTokens());
        description = description == null ? "" : description.strip();
        // 空描述等同失败：放过去只会产出永远召回不到的纯链接 chunk
        if (description.isBlank()) {
            throw new ServiceException("VLM 返回空描述，无法生成可检索文本：file=" + sourceFile);
        }

        // 2. 原图上传资产桶（public-read），拿匿名可达的公网 URL
        String ext = extFromMime(mimeType);
        String filename = "assets/" + documentId + "/" + UUID.randomUUID() + "." + ext;
        StoredFileDTO stored = fileStorageService.uploadAsset(content, filename, mimeType);
        String publicUrl = fileStorageService.getPublicUrl(stored.getUrl());

        // 3. 构造 ImageBlock：description 既作展示与答题正文，也作向量文本（ImageChunker 渲染时会去掉 URL 噪声）
        String caption = stripExt(sourceFile);
        AssetRef asset = new AssetRef(publicUrl, mimeType);
        ImageBlock block = new ImageBlock(Provenance.ofFile(sourceFile), asset, caption, caption, description);

        log.info("图片图生文完成: file={}, descChars={}, url={}", sourceFile, description.length(), publicUrl);
        return ParsedDocument.of(List.of(block), Map.of(
                "parser", getParserType(),
                "mimeType", mimeType == null ? "" : mimeType,
                "descriptionChars", description.length()
        ));
    }

    private static String extract(Map<String, Object> options, String key, String defaultValue) {
        if (options == null) {
            return defaultValue;
        }
        Object v = options.get(key);
        return (v == null || v.toString().isBlank()) ? defaultValue : v.toString();
    }

    /**
     * SVG 栅格化成 PNG 字节，VLM 视觉输入只认栅格格式
     * <p>
     * 必须铺白底：PNGTranscoder 默认透明背景，VLM 解码带 alpha 的 PNG 会把透明区合成为黑或空、返回空描述；
     * 无内在尺寸的 SVG 设宽度上限避免超大画布
     */
    private static byte[] rasterizeSvg(byte[] svg) {
        try {
            PNGTranscoder transcoder = new PNGTranscoder();
            transcoder.addTranscodingHint(PNGTranscoder.KEY_MAX_WIDTH, 1600f);
            transcoder.addTranscodingHint(PNGTranscoder.KEY_BACKGROUND_COLOR, Color.WHITE);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            transcoder.transcode(new TranscoderInput(new ByteArrayInputStream(svg)), new TranscoderOutput(out));
            return out.toByteArray();
        } catch (Exception e) {
            throw new ServiceException("SVG 栅格化失败：" + e.getMessage());
        }
    }

    private static String extFromMime(String mimeType) {
        if (mimeType == null) {
            return "png";
        }
        return switch (mimeType.toLowerCase(Locale.ROOT)) {
            case "image/jpeg", "image/jpg" -> "jpg";
            default -> "png";
        };
    }

    private static String stripExt(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }
}
```
