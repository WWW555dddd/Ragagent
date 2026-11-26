# Phase 4b 执行提示词（数据通道 Ingestion Pipeline）— Part 1/3

> 本提示词自包含，执行者在新会话中按批次顺序粘贴全部 3 个文件（本文件 + part2 + part3），即可落地 testrag 的完整 Ingestion Pipeline 模块。所有源码已内联、包名已替换、审计已剥离，无需查阅蓝图或其他参考文件。

---

## §0 硬约束与差异表（执行者必读）

| # | 项目 | 规则 |
|---|------|------|
| 1 | 包名替换 | `com.nageoffer.ai.ragent.*` → `org.example.testrag.*`；LLM 层按 §2 决策映射 |
| 2 | License 头 | **全部删除**，文件首行直接是 package 声明 |
| 3 | Gson → Hutool | `com.google.gson.Gson` / `JsonParser` / `JsonObject` → `cn.hutool.json.JSONUtil` + `cn.hutool.json.JSONObject`（`JSONUtil.parseObj(str)` 返回 JSONObject，`JSONUtil.toJsonStr(obj)` 序列化） |
| 4 | CollectionUtils → CollUtil | `org.apache.commons.collections4.CollectionUtils` → `cn.hutool.core.collection.CollUtil` |
| 5 | Mapper 注解 | 所有 Mapper 接口**必须加** `@Mapper`（testrag 无 `@MapperScan`） |
| 6 | 审计剥离 | 删除 `@LogRecord` / `bizChangeLogContext` / `BizChangeBizType` / audit 包引用；`bizChangeLogContext.skip()` → 直接 `return`；`putTaskSnapshot` 方法整体删除，execute/upload 中调用处直接移除 |
| 7 | 事务 | delete 方法保留 `@Transactional(rollbackFor = Exception.class)`；update 不加；缓存清理（如有）在事务体内 |
| 8 | 选择性更新 | `IngestionPipelineServiceImpl.update` 保留 loadById + 逐字段非空覆盖（蓝图已是此模式，照抄） |
| 9 | 返回结构 | Controller 用 `Result<T>` / `Results.success()` / `Results.success()`（无参）；异常用 `ClientException` / `ServiceException` |
| 10 | JsonbTypeHandler | DO 中 JSONB 字段加 `@TableField(typeHandler = JsonbTypeHandler.class)`，import `org.example.testrag.knowledge.dao.handler.JsonbTypeHandler` |
| 11 | HttpClientHelper | **不移植**蓝图版本，所有 import 改为 `org.example.testrag.rag.infra.http.HttpClientHelper`（testrag 已有同 API 类） |
| 12 | 用户上下文 | `UserContext.getUsername()` → `org.example.testrag.common.context.UserContext.getUsername()` |
| 13 | 物理删除 | `IngestionPipelineNodeMapper.physicalDeleteByPipelineId` 原生 `@Delete` SQL **原样保留**（绕过 `@TableLogic`） |

### 包名映射速查

| 蓝图类 | testrag 落点 |
|---|---|
| `ingestion.**` | `ingestion.**` |
| `framework.convention.ChatMessage` | `common.convention.ChatMessage` |
| `framework.convention.ChatRequest` | `common.convention.ChatRequest` |
| `infra.enums.Tier` | `rag.infra.enums.Tier` |
| `infra.chat.LLMService` | `rag.infra.chat.LLMService` |
| `infra.util.LLMResponseCleaner` | `rag.infra.util.LLMResponseCleaner` |
| `infra.chat.SiliconFlowChatClient`（新写） | `rag.infra.chat.SiliconFlowChatClient` |
| `rag.controller.request.DocumentSourceRequest` | `ingestion.controller.request.DocumentSourceRequest` |
| `framework.exception.ClientException/ServiceException` | `common.convention.exception.ClientException/ServiceException` |
| `framework.context.UserContext` | `common.context.UserContext` |
| `framework.convention.Result` | `common.convention.result.Result` |
| `framework.web.Results` | `common.convention.result.Results` |
| `rag.infra.http.HttpClientHelper`（testrag 已有） | 直接复用 |
| `config.RagDefaultProperties` | `config.RagDefaultProperties` |

---

## §1 目标与层职责

**目标**：在 testrag 单模块中落地完整的「数据摄取管道」模块——管道/任务 CRUD + 节点链式执行引擎 + Fetcher→Parser→Chunker→Enhancer→Enricher→Indexer 六类节点。

**分层**：
- `controller`：REST 入口，`/ingestion/pipelines/**`、`/ingestion/tasks/**`
- `service`：业务编排（创建管道、执行任务、落库、日志节点）
- `engine`：执行引擎（链式遍历 + 条件评估 + 输出提取）
- `node`：六类节点实现（`IngestionNode` 接口 + `@Component` 注册）
- `strategy.fetcher`：文档获取策略（`DocumentFetcher` 接口 + `HttpUrlFetcher` / `FeishuFetcher`）
- `domain`：枚举 / 设置 / 上下文 / 结果 / 管道定义（纯 POJO）
- `dao`：DO + Mapper（MyBatis-Plus）
- `prompt`：增强/富集默认提示词
- `util`：`PromptTemplateRenderer` / `JsonResponseParser`
- `rag.infra.chat`：LLM 最小抽象（本阶段新增，仅同步 chat）

**复用现有组件**（不创建）：`core.parser.*`、`core.chunk.*`、`core.ingest.*`、`rag.core.vector.*`、`rag.infra.http.HttpClientHelper`、`rag.infra.embedding.EmbeddingService`、`knowledge.dao.handler.JsonbTypeHandler`、`common.*`。

---

## §2 现状盘点 + 关键决策

### 已存在的可复用组件
- `HttpClientHelper`：testrag 已有 `org.example.testrag.rag.infra.http.HttpClientHelper`，API 与蓝图完全一致（`get/getWithLimit/openStream/head` + `HttpFetchResponse/HttpFetchStream/HttpHeadResponse` record），**直接复用**，不移植蓝图版本。
- `syncHttpClient` bean：`HttpClientConfig` 已注册（15s connect / 120s read / 300s call）。
- `AiProviderProperties`：已配 SiliconFlow chat 端点（`endpoints.chat`）+ apiKey，可直接用于 chat client。
- `SaTokenConfig`：拦截 `/**` 放行 `/auth/**`，`/ingestion/**` 自动需登录，**无需修改**。
- `MimeTypeDetector`、`DocumentParser`、`ParserRegistry`、`BlockTextRenderer`、`ChunkingService`、`ChunkEmbeddingService`、`VectorStoreAdmin`、`VectorStoreService`、`RagDefaultProperties`：均已存在。

### 决策 B：引入最小化 LLM 对话抽象（6 个新文件）
testrag 无 `LLMService`/`ChatRequest`/`ChatMessage`/`Tier`/`LLMResponseCleaner`，但 `EnhancerNode`/`EnricherNode`/`JsonResponseParser` 依赖它们。**引入以下 6 文件**：

| 文件 | 简化策略 |
|---|---|
| `rag.infra.enums.Tier` | 原样（FAST/STANDARD/DEEP） |
| `common.convention.ChatMessage` | **简化**：仅 Role(SYSTEM/USER/ASSISTANT) + content + 3 个静态工厂；删除 thinking/sources/retrievedChunks 等 |
| `common.convention.ChatRequest` | **简化**：仅 messages + temperature + maxTokens；删除 topP/topK/thinking/enableTools |
| `rag.infra.chat.LLMService` | 3 个同步 `chat` 重载；删除 `streamChat` |
| `rag.infra.util.LLMResponseCleaner` | 原样（仅 `stripMarkdownCodeFence`） |
| `rag.infra.chat.SiliconFlowChatClient` | **新写**：OpenAI 兼容 `/v1/chat/completions`，用 `syncHttpClient` + `AiProviderProperties`，实现 `LLMService` |

不移植蓝图的 RoutingLLMService、多厂商客户端、流式栈。

### 决策 C：DocumentSourceRequest 落点
蓝图在 `rag.controller.request`，testrag 无。落点 **`ingestion.controller.request.DocumentSourceRequest`**（仅 ingestion 使用）。

### 已知限制（执行者知晓即可，不阻塞编译）
1. **JsonResponseParser 内部用静态 `JSONUtil.parseObj`**：hutool JSONUtil 不支持 JavaTimeModule，蓝图原有同样限制，本阶段接受。
2. **SiliconFlowChatClient 模型名 fallback**：默认用 `Qwen/Qwen2.5-7B-Instruct`（与蓝图一致），生产环境应通过配置覆盖；本阶段接受硬编码。

---

## §3 文件清单与执行批次

| 批次 | 数量 | 文件 |
|---|---|---|
| 1 | 6 | LLM 最小抽象（Tier / ChatMessage / ChatRequest / LLMService / LLMResponseCleaner / SiliconFlowChatClient） |
| 2 | 18 | domain（enums 5 + settings 5 + context 4 + result 2 + pipeline 2） |
| 3 | 8 | dao（entity 4 + mapper 4，加 `@Mapper`） |
| 4 | 2 | util（PromptTemplateRenderer / JsonResponseParser） |
| 5 | 2 | prompt（EnhancerPromptManager / EnricherPromptManager） |
| 6 | 3 | engine（IngestionEngine / ConditionEvaluator / NodeOutputExtractor） |
| 7 | 7 | node（IngestionNode 接口 + Fetcher / Parser / Chunker / Enhancer / Enricher / Indexer） |
| 8 | 4 | strategy.fetcher（DocumentFetcher 接口 + FetchResult record + HttpUrlFetcher + FeishuFetcher） |
| 9 | 4 | service（接口 2 + impl 2） |
| 10 | 2 | controller（IngestionPipelineController / IngestionTaskController） |
| 11 | 4 | vo |
| 12 | 5 | request（含 DocumentSourceRequest） |

---

## §4 批次 1：LLM 最小抽象（6 文件）

### 1. `rag/infra/enums/Tier.java`
```java
package org.example.testrag.rag.infra.enums;

import lombok.Getter;

/**
 * 模型档位枚举
 * 档位表达「质量 / 成本 / 时延预算」，默认档为 STANDARD
 * 每个枚举值的 key 对应档位配置键
 */
@Getter
public enum Tier {

    /**
     * 快速档：低延迟优先，用于高频或低风险任务（标题、歧义、改写、摘要、入库富化/增强）
     */
    FAST("fast"),

    /**
     * 标准档：质量与成本平衡，未显式指定档位时的默认档
     */
    STANDARD("standard"),

    /**
     * 深度档：高质量、高成本，用于深度思考回答
     */
    DEEP("deep");

    /** 对应档位配置键 */
    private final String key;

    Tier(String key) {
        this.key = key;
    }
}
```

### 2. `common/convention/ChatMessage.java`
```java
package org.example.testrag.common.convention;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 对话消息实体（简化版）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessage {

    /** 消息角色类型 */
    public enum Role { SYSTEM, USER, ASSISTANT }

    /** 当前消息的角色 */
    private Role role;

    /** 消息的具体文本内容 */
    private String content;

    public ChatMessage(Role role, String content) {
        this.role = role;
        this.content = content;
    }

    /** 创建系统消息 */
    public static ChatMessage system(String content) {
        return new ChatMessage(Role.SYSTEM, content);
    }

    /** 创建用户消息 */
    public static ChatMessage user(String content) {
        return new ChatMessage(Role.USER, content);
    }

    /** 创建助手消息 */
    public static ChatMessage assistant(String content) {
        return new ChatMessage(Role.ASSISTANT, content);
    }
}
```

### 3. `common/convention/ChatRequest.java`
```java
package org.example.testrag.common.convention;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.Builder.Default;

import java.util.ArrayList;
import java.util.List;

/**
 * 通用大模型请求对象（简化版）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChatRequest {

    /** 完整消息列表 */
    @Default
    private List<ChatMessage> messages = new ArrayList<>();

    /** 采样温度参数，取值 0～2 */
    private Double temperature;

    /** 限制本次回答最多生成的 token 数量 */
    private Integer maxTokens;
}
```

### 4. `rag/infra/chat/LLMService.java`
```java
package org.example.testrag.rag.infra.chat;

import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.rag.infra.enums.Tier;

/**
 * 通用大语言模型（LLM）访问接口（仅同步）
 */
public interface LLMService {

    /** 同步调用（默认档位 STANDARD） */
    String chat(ChatRequest request);

    /** 同步调用（指定档位覆盖） */
    String chat(ChatRequest request, Tier tier);

    /** 同步调用（指定档位覆盖 + 指定优先模型） */
    String chat(ChatRequest request, Tier tier, String preferredModelId);
}
```

### 5. `rag/infra/util/LLMResponseCleaner.java`
```java
package org.example.testrag.rag.infra.util;

import lombok.NoArgsConstructor;

import java.util.regex.Pattern;

/**
 * LLM 输出清理工具类
 */
@NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class LLMResponseCleaner {

    private static final Pattern LEADING_CODE_FENCE = Pattern.compile("^```[\\w-]*\\s*\\n?");
    private static final Pattern TRAILING_CODE_FENCE = Pattern.compile("\\n?```\\s*$");

    /** 移除 Markdown 代码块围栏（例如 ```json ... ```） */
    public static String stripMarkdownCodeFence(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.trim();
        cleaned = LEADING_CODE_FENCE.matcher(cleaned).replaceFirst("");
        cleaned = TRAILING_CODE_FENCE.matcher(cleaned).replaceFirst("");
        return cleaned.trim();
    }
}
```

### 6. `rag/infra/chat/SiliconFlowChatClient.java`
```java
package org.example.testrag.rag.infra.chat;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.config.AiProviderProperties;
import org.example.testrag.rag.infra.enums.Tier;
import org.example.testrag.common.convention.exception.ServiceException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * SiliconFlow chat 客户端（OpenAI 兼容协议 /v1/chat/completions）
 * <p>
 * Tier 路由简化：FAST/STANDARD/DEEP 均使用同一模型（硬编码 fallback），
 * preferredModelId 非空时优先使用；生产环境应通过配置中心下发各档位模型映射。
 */
@Slf4j
@Component
public class SiliconFlowChatClient implements LLMService {

    private static final String DEFAULT_MODEL = "Qwen/Qwen2.5-7B-Instruct";
    private static final MediaType JSON_MEDIA = MediaType.parse("application/json");

    private final OkHttpClient httpClient;
    private final AiProviderProperties properties;

    public SiliconFlowChatClient(
            @Qualifier("syncHttpClient") OkHttpClient httpClient,
            AiProviderProperties properties) {
        this.httpClient = httpClient;
        this.properties = properties;
    }

    @Override
    public String chat(ChatRequest request) {
        return chat(request, Tier.STANDARD, null);
    }

    @Override
    public String chat(ChatRequest request, Tier tier) {
        return chat(request, tier, null);
    }

    @Override
    public String chat(ChatRequest request, Tier tier, String preferredModelId) {
        String model = StringUtils.hasText(preferredModelId) ? preferredModelId : DEFAULT_MODEL;
        String endpoint = buildEndpoint();
        String apiKey = resolveApiKey();

        JSONObject payload = new JSONObject();
        payload.set("model", model);
        payload.set("messages", buildMessages(request));
        if (request.getTemperature() != null) {
            payload.set("temperature", request.getTemperature());
        }
        if (request.getMaxTokens() != null) {
            payload.set("max_tokens", request.getMaxTokens());
        }

        RequestBody body = RequestBody.create(payload.toString(), JSON_MEDIA);
        Request.Builder builder = new Request.Builder().url(endpoint).post(body);
        if (StringUtils.hasText(apiKey)) {
            builder.addHeader("Authorization", "Bearer " + apiKey);
        }

        try (Response response = httpClient.newCall(builder.build()).execute()) {
            ResponseBody rb = response.body();
            if (!response.isSuccessful() || rb == null) {
                String err = rb != null ? rb.string() : "HTTP " + response.code();
                throw new ServiceException("SiliconFlow chat 调用失败: " + err);
            }
            JSONObject root = JSONUtil.parseObj(rb.string());
            JSONArray choices = root.getJSONArray("choices");
            if (choices == null || choices.isEmpty()) {
                return "";
            }
            JSONObject message = choices.getJSONObject(0).getJSONObject("message");
            return message == null ? "" : message.getStr("content", "");
        } catch (IOException e) {
            throw new ServiceException("SiliconFlow chat 网络异常: " + e.getMessage());
        }
    }

    private String buildEndpoint() {
        AiProviderProperties.Provider sf = properties.getSiliconflow();
        if (sf == null) {
            throw new ServiceException("缺少 SiliconFlow 提供方配置");
        }
        String url = sf.getUrl();
        if (!StringUtils.hasText(url)) {
            throw new ServiceException("SiliconFlow url 未配置");
        }
        String chatPath = sf.getEndpoints() != null && StringUtils.hasText(sf.getEndpoints().getChat())
                ? sf.getEndpoints().getChat()
                : "/v1/chat/completions";
        return url.replaceAll("/+$", "") + chatPath;
    }

    private String resolveApiKey() {
        AiProviderProperties.Provider sf = properties.getSiliconflow();
        return sf != null ? sf.getApiKey() : null;
    }

    private JSONArray buildMessages(ChatRequest request) {
        JSONArray arr = new JSONArray();
        List<ChatMessage> msgs = request.getMessages() != null ? request.getMessages() : new ArrayList<>();
        for (ChatMessage m : msgs) {
            JSONObject obj = new JSONObject();
            obj.set("role", roleToString(m.getRole()));
            obj.set("content", m.getContent() == null ? "" : m.getContent());
            arr.add(obj);
        }
        return arr;
    }

    private String roleToString(ChatMessage.Role role) {
        if (role == null) return "user";
        return switch (role) {
            case SYSTEM -> "system";
            case USER -> "user";
            case ASSISTANT -> "assistant";
        };
    }
}
```

---

## §4 批次 2：domain（18 文件）

### 7. `ingestion/domain/enums/SourceType.java`
```java
package org.example.testrag.ingestion.domain.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 文档源类型枚举：file / url / feishu */
@Getter
@RequiredArgsConstructor
public enum SourceType {

    FILE("file"),
    URL("url"),
    FEISHU("feishu");

    private final String value;

    @JsonCreator
    public static SourceType fromValue(String value) {
        if (value == null) return null;
        String normalized = normalize(value);
        for (SourceType type : values()) {
            if (type.value.equalsIgnoreCase(normalized) || type.name().equalsIgnoreCase(normalized)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown source type: " + value);
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase().replace('-', '_');
    }

    @JsonValue
    public String getValue() { return value; }
}
```

### 8. `ingestion/domain/enums/IngestionStatus.java`
```java
package org.example.testrag.ingestion.domain.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 摄取任务状态：pending / running / failed / completed */
@Getter
@RequiredArgsConstructor
public enum IngestionStatus {

    PENDING("pending"),
    RUNNING("running"),
    FAILED("failed"),
    COMPLETED("completed");

    private final String value;

    @JsonCreator
    public static IngestionStatus fromValue(String value) {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase().replace('-', '_');
        for (IngestionStatus status : values()) {
            if (status.value.equalsIgnoreCase(normalized) || status.name().equalsIgnoreCase(normalized)) {
                return status;
            }
        }
        throw new IllegalArgumentException("Unknown ingestion status: " + value);
    }

    @JsonValue
    public String getValue() { return value; }
}
```

### 9. `ingestion/domain/enums/IngestionNodeType.java`
```java
package org.example.testrag.ingestion.domain.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 摄取节点类型：fetcher / parser / enhancer / chunker / enricher / indexer */
@Getter
@RequiredArgsConstructor
public enum IngestionNodeType {

    FETCHER("fetcher"),
    PARSER("parser"),
    ENHANCER("enhancer"),
    CHUNKER("chunker"),
    ENRICHER("enricher"),
    INDEXER("indexer");

    private final String value;

    public static IngestionNodeType fromValue(String value) {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase().replace('-', '_');
        for (IngestionNodeType type : values()) {
            if (type.value.equalsIgnoreCase(normalized) || type.name().equalsIgnoreCase(normalized)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown node type: " + value);
    }
}
```

### 10. `ingestion/domain/enums/EnhanceType.java`
```java
package org.example.testrag.ingestion.domain.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 文档增强类型：context_enhance / keywords / questions / metadata */
@Getter
@RequiredArgsConstructor
public enum EnhanceType {

    CONTEXT_ENHANCE("context_enhance"),
    KEYWORDS("keywords"),
    QUESTIONS("questions"),
    METADATA("metadata");

    private final String value;

    @JsonCreator
    public static EnhanceType fromValue(String value) {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase().replace('-', '_');
        for (EnhanceType type : values()) {
            if (type.value.equalsIgnoreCase(normalized) || type.name().equalsIgnoreCase(normalized)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown enhance type: " + value);
    }

    @JsonValue
    public String getValue() { return value; }
}
```

### 11. `ingestion/domain/enums/ChunkEnrichType.java`
```java
package org.example.testrag.ingestion.domain.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 文本块富集类型：keywords / summary / metadata */
@Getter
@RequiredArgsConstructor
public enum ChunkEnrichType {

    KEYWORDS("keywords"),
    SUMMARY("summary"),
    METADATA("metadata");

    private final String value;

    @JsonCreator
    public static ChunkEnrichType fromValue(String value) {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase().replace('-', '_');
        for (ChunkEnrichType type : values()) {
            if (type.value.equalsIgnoreCase(normalized) || type.name().equalsIgnoreCase(normalized)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown chunk enrich type: " + value);
    }

    @JsonValue
    public String getValue() { return value; }
}
```

### 12. `ingestion/domain/settings/ParserSettings.java`
```java
package org.example.testrag.ingestion.domain.settings;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/** 解析器设置实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ParserSettings {

    /** 解析规则列表（按 MIME 类型匹配解析器） */
    private List<ParserRule> rules;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ParserRule {
        /** 文档类型，如 PDF、WORD、MARKDOWN、ALL */
        private String mimeType;
        /** 解析器的额外配置选项 */
        private Map<String, Object> options;
    }
}
```

### 13. `ingestion/domain/settings/ChunkerSettings.java`
```java
package org.example.testrag.ingestion.domain.settings;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 分块器设置实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChunkerSettings {

    /** 分块策略（已废弃，保留只为 UI 兼容，后端不再读取） */
    private String strategy;

    /** 块的目标大小（字符数或token数） */
    private Integer chunkSize;

    /** 相邻块之间的重叠大小 */
    private Integer overlapSize;

    /** 自定义分割符 */
    private String separator;

    /** 表格每个 chunk 的最大数据行数（可空） */
    private Integer rowsPerChunk;
}
```

### 14. `ingestion/domain/settings/EnhancerSettings.java`
```java
package org.example.testrag.ingestion.domain.settings;

import org.example.testrag.ingestion.domain.enums.EnhanceType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 增强器设置实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EnhancerSettings {

    /** 用于增强处理的模型ID（可为 null，走硬编码 fallback） */
    private String modelId;

    /** 要执行的增强任务列表 */
    private List<EnhanceTask> tasks;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class EnhanceTask {
        private EnhanceType type;
        private String systemPrompt;
        private String userPromptTemplate;
    }
}
```

### 15. `ingestion/domain/settings/EnricherSettings.java`
```java
package org.example.testrag.ingestion.domain.settings;

import org.example.testrag.ingestion.domain.enums.ChunkEnrichType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 富集器设置实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EnricherSettings {

    /** 模型ID（可为 null） */
    private String modelId;

    /** 是否将文档元数据附加到分块（默认 true） */
    private Boolean attachDocumentMetadata;

    /** 要执行的富集任务列表 */
    private List<ChunkEnrichTask> tasks;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ChunkEnrichTask {
        private ChunkEnrichType type;
        private String systemPrompt;
        private String userPromptTemplate;
    }
}
```

### 16. `ingestion/domain/settings/IndexerSettings.java`
```java
package org.example.testrag.ingestion.domain.settings;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 索引器设置实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IndexerSettings {

    /** 用于生成向量嵌入的模型标识 */
    private String embeddingModel;

    /** 要存储的元数据字段列表（白名单） */
    private List<String> metadataFields;
}
```

### 17. `ingestion/domain/context/IngestionContext.java`
```java
package org.example.testrag.ingestion.domain.context;

import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.core.parser.model.AssetRef;
import org.example.testrag.ingestion.domain.enums.IngestionStatus;
import org.example.testrag.rag.core.vector.VectorSpaceId;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 文档摄取上下文实体：管道执行期间承载和传递所有中间数据 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IngestionContext {

    /** 摄取任务的唯一标识符 */
    private String taskId;

    /** 执行本次摄取的管道ID */
    private String pipelineId;

    /** 文档源信息 */
    private DocumentSource source;

    /** 文档的原始字节数据 */
    private byte[] rawBytes;

    /** 文档的MIME类型 */
    private String mimeType;

    /** 解析后的纯文本内容 */
    private String rawText;

    /** 结构化解析后的文档对象 */
    private StructuredDocument document;

    /** 文档切分后的文本块列表 */
    private List<EmbeddedChunk> chunks;

    /** 向量落点：分区 + 嵌入模型 + 维度 */
    private VectorTarget vectorTarget;

    /** 经过增强处理后的文本内容 */
    private String enhancedText;

    /** 从文档中提取的关键词列表 */
    private List<String> keywords;

    /** 基于文档内容生成的问题列表 */
    private List<String> questions;

    /** 摄取过程中的元数据信息 */
    private Map<String, Object> metadata;

    /** 向量空间ID */
    private VectorSpaceId vectorSpaceId;

    /** 当前摄取任务的状态 */
    private IngestionStatus status;

    /** 管道执行过程中的节点日志列表 */
    private List<NodeLog> logs;

    /** 摄取过程中发生的异常信息 */
    private Throwable error;

    /** 是否跳过 IndexerNode 的向量写入 */
    @Builder.Default
    private boolean skipIndexerWrite = false;

    /** 文档级资产引用列表 */
    @Builder.Default
    private List<AssetRef> assets = new ArrayList<>();
}
```

### 18. `ingestion/domain/context/StructuredDocument.java`
```java
package org.example.testrag.ingestion.domain.context;

import org.example.testrag.core.parser.model.Block;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/** 结构化文档实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StructuredDocument {

    /** 文档的纯文本内容 */
    private String text;

    /** 章节结构列表（向后兼容保留，新链路以 blocks 为准） */
    private List<StructuredSection> sections;

    /** 表格列表（向后兼容保留） */
    private List<StructuredTable> tables;

    /** 元数据 */
    private Map<String, Object> metadata;

    /** 结构化 Block 列表（v1.1 多模态改造引入，作为 ChunkerNode 的输入） */
    private List<Block> blocks;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class StructuredSection {
        private String title;
        private Integer level;
        private String content;
        private Integer startOffset;
        private Integer endOffset;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class StructuredTable {
        private String title;
        private List<List<String>> rows;
        private Integer startOffset;
        private Integer endOffset;
    }
}
```

### 19. `ingestion/domain/context/DocumentSource.java`
```java
package org.example.testrag.ingestion.domain.context;

import org.example.testrag.ingestion.domain.enums.SourceType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/** 文档源实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DocumentSource {

    /** 文档源类型：file / url / feishu */
    private SourceType type;

    /** 文档的访问位置 */
    private String location;

    /** 文档的文件名 */
    private String fileName;

    /** 访问凭证（如 API Token、app_id/app_secret） */
    private Map<String, String> credentials;
}
```

### 20. `ingestion/domain/context/NodeLog.java`
```java
package org.example.testrag.ingestion.domain.context;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/** 管道节点日志实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NodeLog {

    /** 节点的唯一标识符 */
    private String nodeId;

    /** 节点类型 */
    private String nodeType;

    /** 节点执行的日志消息 */
    private String message;

    /** 节点执行耗时（毫秒） */
    private long durationMs;

    /** 节点是否执行成功 */
    private boolean success;

    /** 节点执行失败时的错误信息 */
    private String error;

    /** 节点的输出数据摘要 */
    private Map<String, Object> output;
}
```

### 21. `ingestion/domain/result/NodeResult.java`
```java
package org.example.testrag.ingestion.domain.result;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 节点执行结果 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NodeResult {

    /** 节点是否执行成功 */
    private boolean success;

    /** 是否应继续执行后续节点 */
    private boolean shouldContinue;

    /** 结果消息说明 */
    private String message;

    /** 节点执行失败时的异常信息 */
    private Throwable error;

    public static NodeResult ok() {
        return NodeResult.builder().success(true).shouldContinue(true).build();
    }

    public static NodeResult ok(String message) {
        return NodeResult.builder().success(true).shouldContinue(true).message(message).build();
    }

    public static NodeResult skip(String reason) {
        return NodeResult.builder().success(true).shouldContinue(true).message("Skipped: " + reason).build();
    }

    public static NodeResult fail(Throwable error) {
        return NodeResult.builder()
                .success(false)
                .shouldContinue(false)
                .error(error)
                .message(error == null ? null : error.getMessage())
                .build();
    }

    public static NodeResult terminate(String reason) {
        return NodeResult.builder().success(true).shouldContinue(false).message(reason).build();
    }
}
```

### 22. `ingestion/domain/result/IngestionResult.java`
```java
package org.example.testrag.ingestion.domain.result;

import org.example.testrag.ingestion.domain.enums.IngestionStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 摄取任务最终结果 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IngestionResult {

    /** 摄取任务的唯一标识符 */
    private String taskId;

    /** 执行本次摄取的管道ID */
    private String pipelineId;

    /** 摄取任务的最终状态 */
    private IngestionStatus status;

    /** 文档被切分成的块数量 */
    private Integer chunkCount;

    /** 执行结果的消息说明 */
    private String message;
}
```

### 23. `ingestion/domain/pipeline/PipelineDefinition.java`
```java
package org.example.testrag.ingestion.domain.pipeline;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 摄取管道定义 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PipelineDefinition {

    private String id;
    private String name;
    private String description;

    /** 节点配置列表（按执行顺序排列） */
    private List<NodeConfig> nodes;
}
```

### 24. `ingestion/domain/pipeline/NodeConfig.java`
```java
package org.example.testrag.ingestion.domain.pipeline;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 管道节点配置 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NodeConfig {

    /** 节点的唯一标识符 */
    private String nodeId;

    /** 节点类型，如 fetcher、parser 等 */
    private String nodeType;

    /** 节点的配置参数 */
    private JsonNode settings;

    /** 节点执行的条件表达式 */
    private JsonNode condition;

    /** 下一个节点ID */
    private String nextNodeId;
}
```

---

## §4 批次 3：dao（8 文件）

### 25. `ingestion/dao/entity/IngestionPipelineDO.java`
```java
package org.example.testrag.ingestion.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/** 数据摄取管道实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_ingestion_pipeline")
public class IngestionPipelineDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    private String name;

    private String description;

    private String createdBy;

    private String updatedBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    @TableLogic
    private Integer deleted;
}
```

### 26. `ingestion/dao/entity/IngestionPipelineNodeDO.java`
```java
package org.example.testrag.ingestion.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import org.example.testrag.knowledge.dao.handler.JsonbTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/** 摄取流水线节点实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_ingestion_pipeline_node")
public class IngestionPipelineNodeDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    private String pipelineId;

    private String nodeId;

    /** 节点类型：fetcher / parser / chunker / indexer 等 */
    private String nodeType;

    private String nextNodeId;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String settingsJson;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String conditionJson;

    private String createdBy;

    private String updatedBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    @TableLogic
    private Integer deleted;
}
```

### 27. `ingestion/dao/entity/IngestionTaskDO.java`
```java
package org.example.testrag.ingestion.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import org.example.testrag.knowledge.dao.handler.JsonbTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/** 摄取任务实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_ingestion_task")
public class IngestionTaskDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    private String pipelineId;

    /** 数据源类型 */
    private String sourceType;

    /** 数据源位置 */
    private String sourceLocation;

    /** 源文件名 */
    private String sourceFileName;

    /** 任务状态 */
    private String status;

    /** 切片数量 */
    private Integer chunkCount;

    /** 错误详情 */
    private String errorMessage;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String logsJson;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String metadataJson;

    private Date startedAt;

    private Date completedAt;

    private String createdBy;

    private String updatedBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    @TableLogic
    private Integer deleted;
}
```

### 28. `ingestion/dao/entity/IngestionTaskNodeDO.java`
```java
package org.example.testrag.ingestion.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/** 摄取任务节点运行记录实体 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_ingestion_task_node")
public class IngestionTaskNodeDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    private String taskId;

    private String pipelineId;

    private String nodeId;

    private String nodeType;

    private Integer nodeOrder;

    /** success / failed / skipped */
    private String status;

    private Long durationMs;

    private String message;

    private String errorMessage;

    private String outputJson;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    @TableLogic
    private Integer deleted;
}
```

### 29. `ingestion/dao/mapper/IngestionPipelineMapper.java`
```java
package org.example.testrag.ingestion.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.ingestion.dao.entity.IngestionPipelineDO;

@Mapper
public interface IngestionPipelineMapper extends BaseMapper<IngestionPipelineDO> {
}
```

### 30. `ingestion/dao/mapper/IngestionPipelineNodeMapper.java`
```java
package org.example.testrag.ingestion.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.example.testrag.ingestion.dao.entity.IngestionPipelineNodeDO;

@Mapper
public interface IngestionPipelineNodeMapper extends BaseMapper<IngestionPipelineNodeDO> {

    /** 物理删除：绕过 @TableLogic，用于 upsertNodes 全量重建 */
    @Delete("DELETE FROM t_ingestion_pipeline_node WHERE pipeline_id = #{pipelineId}")
    int physicalDeleteByPipelineId(@Param("pipelineId") String pipelineId);
}
```

### 31. `ingestion/dao/mapper/IngestionTaskMapper.java`
```java
package org.example.testrag.ingestion.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.ingestion.dao.entity.IngestionTaskDO;

@Mapper
public interface IngestionTaskMapper extends BaseMapper<IngestionTaskDO> {
}
```

### 32. `ingestion/dao/mapper/IngestionTaskNodeMapper.java`
```java
package org.example.testrag.ingestion.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.ingestion.dao.entity.IngestionTaskNodeDO;

@Mapper
public interface IngestionTaskNodeMapper extends BaseMapper<IngestionTaskNodeDO> {
}
```

---

## §4 批次 4：util（2 文件）

### 33. `ingestion/util/PromptTemplateRenderer.java`
```java
package org.example.testrag.ingestion.util;

import java.util.Map;

/** 提示词模板渲染器：{{key}} 变量替换 */
public final class PromptTemplateRenderer {

    private PromptTemplateRenderer() {}

    public static String render(String template, Map<String, Object> variables) {
        if (template == null || template.isBlank()) {
            return template;
        }
        String out = template;
        if (variables != null) {
            for (Map.Entry<String, Object> entry : variables.entrySet()) {
                String key = "{{" + entry.getKey() + "}}";
                String value = entry.getValue() == null ? "" : String.valueOf(entry.getValue());
                out = out.replace(key, value);
            }
        }
        return out;
    }
}
```

### 34. `ingestion/util/JsonResponseParser.java`
```java
package org.example.testrag.ingestion.util;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import org.example.testrag.rag.infra.util.LLMResponseCleaner;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON 响应解析器：解析 LLM 返回的 JSON 字符串 */
public final class JsonResponseParser {

    private JsonResponseParser() {}

    public static List<String> parseStringList(String raw) {
        if (StrUtil.isBlank(raw)) return List.of();
        try {
            String cleaned = LLMResponseCleaner.stripMarkdownCodeFence(raw);
            String trimmed = extractJsonBody(cleaned);
            JSONArray arr = JSONUtil.parseArray(trimmed);
            if (arr == null) return List.of();
            List<String> result = new java.util.ArrayList<>(arr.size());
            for (int i = 0; i < arr.size(); i++) {
                Object v = arr.get(i);
                result.add(v == null ? null : String.valueOf(v));
            }
            return result;
        } catch (Exception e) {
            return List.of();
        }
    }

    public static Map<String, Object> parseObject(String raw) {
        if (StrUtil.isBlank(raw)) return Collections.emptyMap();
        try {
            String cleaned = LLMResponseCleaner.stripMarkdownCodeFence(raw);
            String trimmed = extractJsonBody(cleaned);
            JSONObject obj = JSONUtil.parseObj(trimmed);
            if (obj == null) return Collections.emptyMap();
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : obj) {
                result.put(entry.getKey(), entry.getValue());
            }
            return result;
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private static String extractJsonBody(String raw) {
        int objStart = raw.indexOf('{');
        int arrStart = raw.indexOf('[');
        int start;
        if (objStart < 0) {
            start = arrStart;
        } else if (arrStart < 0) {
            start = objStart;
        } else {
            start = Math.min(objStart, arrStart);
        }
        if (start < 0) return raw;
        int objEnd = raw.lastIndexOf('}');
        int arrEnd = raw.lastIndexOf(']');
        int end = Math.max(objEnd, arrEnd);
        if (end < 0 || end <= start) return raw.substring(start);
        return raw.substring(start, end + 1);
    }
}
```

---

## §4 批次 5：prompt（2 文件）

### 35. `ingestion/prompt/EnhancerPromptManager.java`
```java
package org.example.testrag.ingestion.prompt;

import org.example.testrag.ingestion.domain.enums.EnhanceType;

import java.util.EnumMap;
import java.util.Map;

/** 增强器默认系统提示词管理器 */
public final class EnhancerPromptManager {

    private static final Map<EnhanceType, String> DEFAULT_SYSTEM_PROMPTS = new EnumMap<>(EnhanceType.class);

    static {
        DEFAULT_SYSTEM_PROMPTS.put(EnhanceType.CONTEXT_ENHANCE, """
                你是文档整理专家。请对以下可能存在格式问题的文档内容进行整理：
                1. 修复明显的格式错误（表格错位、段落混乱）
                2. 保持原文核心信息完整
                3. 保持专业术语准确性
                4. 直接输出整理后的文本，不要添加任何解释
                """);

        DEFAULT_SYSTEM_PROMPTS.put(EnhanceType.KEYWORDS, """
                从文本中提取 5-15 个最重要的关键词/短语。
                优先选择：专业术语、核心概念、重要实体名称。
                输出格式：JSON 数组，如 ["关键词1", "关键词2"]
                只输出 JSON，不要其他内容。
                """);

        DEFAULT_SYSTEM_PROMPTS.put(EnhanceType.QUESTIONS, """
                根据文本内容生成 3-5 个有价值的问题，帮助读者理解核心内容。
                输出格式：JSON 数组，如 ["问题1", "问题2"]
                只输出 JSON，不要其他内容。
                """);

        DEFAULT_SYSTEM_PROMPTS.put(EnhanceType.METADATA, """
                从文本中提取重要的结构化信息，整理为 JSON 对象。
                字段尽量使用英文键名，值类型使用 string/number/array/object。
                只输出 JSON，不要其他内容。
                """);
    }

    private EnhancerPromptManager() {}

    public static String systemPrompt(EnhanceType type) {
        return DEFAULT_SYSTEM_PROMPTS.get(type);
    }
}
```

### 36. `ingestion/prompt/EnricherPromptManager.java`
```java
package org.example.testrag.ingestion.prompt;

import org.example.testrag.ingestion.domain.enums.ChunkEnrichType;

import java.util.EnumMap;
import java.util.Map;

/** 富集器默认系统提示词管理器 */
public final class EnricherPromptManager {

    private static final Map<ChunkEnrichType, String> DEFAULT_SYSTEM_PROMPTS = new EnumMap<>(ChunkEnrichType.class);

    static {
        DEFAULT_SYSTEM_PROMPTS.put(ChunkEnrichType.KEYWORDS, """
                从文本片段中提取 3-8 个关键词/短语。
                输出格式：JSON 数组，如 ["关键词1", "关键词2"]
                只输出 JSON，不要其他内容。
                """);

        DEFAULT_SYSTEM_PROMPTS.put(ChunkEnrichType.SUMMARY, """
                请用 1-3 句话对文本片段进行摘要，保持关键信息完整。
                直接输出摘要文本，不要添加标题或解释。
                """);

        DEFAULT_SYSTEM_PROMPTS.put(ChunkEnrichType.METADATA, """
                从文本片段中抽取可结构化的信息，输出 JSON 对象。
                只输出 JSON，不要其他内容。
                """);
    }

    private EnricherPromptManager() {}

    public static String systemPrompt(ChunkEnrichType type) {
        return DEFAULT_SYSTEM_PROMPTS.get(type);
    }
}
```

---

## §4 批次 6：engine（3 文件）

### 37. `ingestion/engine/IngestionEngine.java`
```java
package org.example.testrag.ingestion.engine;

import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.context.NodeLog;
import org.example.testrag.ingestion.domain.enums.IngestionStatus;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.pipeline.PipelineDefinition;
import org.example.testrag.ingestion.domain.result.NodeResult;
import org.example.testrag.ingestion.node.IngestionNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.stream.Collectors;

/** 流水线执行引擎：基于节点连线的链式执行 */
@Slf4j
@Component
public class IngestionEngine {

    private final Map<String, IngestionNode> nodeMap;
    private final ConditionEvaluator conditionEvaluator;
    private final NodeOutputExtractor outputExtractor;

    public IngestionEngine(
            List<IngestionNode> nodes,
            ConditionEvaluator conditionEvaluator,
            NodeOutputExtractor outputExtractor) {
        this.nodeMap = nodes.stream()
                .collect(Collectors.toMap(IngestionNode::getNodeType, n -> n));
        this.conditionEvaluator = conditionEvaluator;
        this.outputExtractor = outputExtractor;
    }

    /** 执行流水线 */
    public IngestionContext execute(PipelineDefinition pipeline, IngestionContext context) {
        if (context.getLogs() == null) {
            context.setLogs(new ArrayList<>());
        }
        context.setStatus(IngestionStatus.RUNNING);

        Map<String, NodeConfig> nodeConfigMap = buildNodeConfigMap(pipeline.getNodes());
        validatePipeline(nodeConfigMap);

        List<String> startNodeIds = findStartNodes(nodeConfigMap);
        if (startNodeIds.isEmpty()) {
            throw new ClientException("流水线未找到起始节点");
        }
        if (startNodeIds.size() > 1) {
            throw new ClientException("流水线存在多个起始节点: " + String.join(", ", startNodeIds));
        }
        String startNodeId = startNodeIds.get(0);
        if (!StringUtils.hasText(startNodeId)) {
            throw new ClientException("流水线未找到起始节点");
        }

        log.info("流水线从节点开始执行: {}", startNodeId);
        executeChain(startNodeId, nodeConfigMap, context);

        if (context.getStatus() == IngestionStatus.RUNNING) {
            context.setStatus(IngestionStatus.COMPLETED);
        }
        return context;
    }

    private Map<String, NodeConfig> buildNodeConfigMap(List<NodeConfig> nodes) {
        if (nodes == null) return Collections.emptyMap();
        return nodes.stream().collect(Collectors.toMap(NodeConfig::getNodeId, n -> n));
    }

    private void validatePipeline(Map<String, NodeConfig> nodeConfigMap) {
        Set<String> visited = new HashSet<>();
        for (String nodeId : nodeConfigMap.keySet()) {
            if (visited.contains(nodeId)) continue;
            Set<String> path = new HashSet<>();
            String current = nodeId;
            while (current != null) {
                if (path.contains(current)) {
                    throw new ClientException("流水线存在环: " + current);
                }
                path.add(current);
                visited.add(current);
                NodeConfig config = nodeConfigMap.get(current);
                if (config == null) break;
                String nextId = config.getNextNodeId();
                if (StringUtils.hasText(nextId)) {
                    if (!nodeConfigMap.containsKey(nextId)) {
                        throw new ClientException("找不到下一个节点: " + nextId + "，被节点 " + current + " 引用");
                    }
                    current = nextId;
                } else {
                    break;
                }
            }
        }
    }

    private List<String> findStartNodes(Map<String, NodeConfig> nodeConfigMap) {
        Set<String> referencedNodes = nodeConfigMap.values().stream()
                .map(NodeConfig::getNextNodeId)
                .filter(StringUtils::hasText)
                .collect(Collectors.toSet());

        return nodeConfigMap.keySet().stream()
                .filter(nodeId -> !referencedNodes.contains(nodeId))
                .sorted(Comparator.nullsFirst(Comparator.naturalOrder()))
                .toList();
    }

    private void executeChain(String nodeId, Map<String, NodeConfig> nodeConfigMap, IngestionContext context) {
        String currentNodeId = nodeId;
        int executedCount = 0;
        final int maxNodes = nodeConfigMap.size();

        while (currentNodeId != null) {
            if (executedCount++ > maxNodes) {
                throw new ClientException("执行节点数超过上限，可能存在死循环");
            }
            NodeConfig config = nodeConfigMap.get(currentNodeId);
            if (config == null) {
                log.warn("未找到节点配置: {}", currentNodeId);
                break;
            }
            log.info("开始执行节点: {}", currentNodeId);
            NodeResult result = executeNode(context, config);
            if (!result.isSuccess()) {
                context.setStatus(IngestionStatus.FAILED);
                context.setError(result.getError());
                log.error("节点 {} 执行失败: {}", currentNodeId, result.getMessage());
                break;
            }
            if (!result.isShouldContinue()) {
                log.info("流水线在节点 {} 停止", currentNodeId);
                break;
            }
            currentNodeId = config.getNextNodeId();
        }
        log.info("流水线执行完成，共执行 {} 个节点", executedCount);
    }

    private NodeResult executeNode(IngestionContext context, NodeConfig nodeConfig) {
        String nodeType = nodeConfig.getNodeType();
        String nodeId = nodeConfig.getNodeId();
        IngestionNode node = nodeMap.get(nodeType);
        if (node == null) {
            return NodeResult.fail(new IllegalStateException("未找到节点类型: " + nodeType));
        }

        if (nodeConfig.getCondition() != null && !nodeConfig.getCondition().isNull()) {
            if (!conditionEvaluator.evaluate(context, nodeConfig.getCondition())) {
                NodeResult skip = NodeResult.skip("条件未满足");
                context.getLogs().add(NodeLog.builder()
                        .nodeId(nodeId)
                        .nodeType(nodeType)
                        .message(skip.getMessage())
                        .durationMs(0)
                        .success(true)
                        .output(outputExtractor.extract(context, nodeConfig))
                        .build());
                return skip;
            }
        }

        long start = System.currentTimeMillis();
        try {
            NodeResult result = node.execute(context, nodeConfig);
            long duration = System.currentTimeMillis() - start;
            context.getLogs().add(NodeLog.builder()
                    .nodeId(nodeId)
                    .nodeType(nodeType)
                    .message(result.getMessage())
                    .durationMs(duration)
                    .success(result.isSuccess())
                    .error(result.getError() == null ? null : result.getError().getMessage())
                    .output(outputExtractor.extract(context, nodeConfig))
                    .build());
            log.info("节点 {} 执行完成，耗时 {}ms: {}", nodeId, duration, result.getMessage());
            return result;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            context.getLogs().add(NodeLog.builder()
                    .nodeId(nodeId)
                    .nodeType(nodeType)
                    .message(e.getMessage())
                    .durationMs(duration)
                    .success(false)
                    .error(e.getMessage())
                    .output(outputExtractor.extract(context, nodeConfig))
                    .build());
            log.error("节点 {} 执行失败，耗时 {}ms", nodeId, duration, e);
            return NodeResult.fail(e);
        }
    }
}
```

### 38. `ingestion/engine/ConditionEvaluator.java`
```java
package org.example.testrag.ingestion.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.function.IntPredicate;

/** 条件评估器：按 JSON DSL 或 SpEL 表达式评估节点执行条件 */
@Component
public class ConditionEvaluator {

    private final ObjectMapper objectMapper;
    private final ExpressionParser parser = new SpelExpressionParser();

    public ConditionEvaluator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public boolean evaluate(IngestionContext context, JsonNode condition) {
        return isStructurallyValid(condition) && evaluateValid(context, condition);
    }

    private boolean isStructurallyValid(JsonNode condition) {
        if (condition == null || condition.isNull() || condition.isBoolean() || condition.isTextual()) {
            return true;
        }
        if (!condition.isObject()) return false;
        if (condition.has("all")) return isStructurallyValidGroup(condition.get("all"));
        if (condition.has("any")) return isStructurallyValidGroup(condition.get("any"));
        if (condition.has("not")) return isStructurallyValid(condition.get("not"));
        if (condition.has("field")) return StringUtils.hasText(condition.path("field").asText(null));
        return false;
    }

    private boolean isStructurallyValidGroup(JsonNode node) {
        if (node == null || !node.isArray()) return false;
        for (JsonNode item : node) {
            if (!isStructurallyValid(item)) return false;
        }
        return true;
    }

    private boolean evaluateValid(IngestionContext context, JsonNode condition) {
        if (condition == null || condition.isNull()) return true;
        if (condition.isBoolean()) return condition.asBoolean();
        if (condition.isTextual()) return evalSpel(context, condition.asText());
        if (condition.isObject()) {
            if (condition.has("all")) return evalAll(context, condition.get("all"));
            if (condition.has("any")) return evalAny(context, condition.get("any"));
            if (condition.has("not")) return !evaluateValid(context, condition.get("not"));
            if (condition.has("field")) return evalRule(context, condition);
        }
        return false;
    }

    private boolean evalAll(IngestionContext context, JsonNode node) {
        if (node == null || !node.isArray()) return false;
        for (JsonNode item : node) {
            if (!evaluateValid(context, item)) return false;
        }
        return true;
    }

    private boolean evalAny(IngestionContext context, JsonNode node) {
        if (node == null || !node.isArray()) return false;
        for (JsonNode item : node) {
            if (evaluateValid(context, item)) return true;
        }
        return false;
    }

    private boolean evalRule(IngestionContext context, JsonNode node) {
        String field = node.path("field").asText(null);
        if (!StringUtils.hasText(field)) return false;
        String operator = node.path("operator").asText("eq");
        JsonNode valueNode = node.get("value");
        Object left = readField(context, field);
        Object right = valueNode == null ? null : objectMapper.convertValue(valueNode, Object.class);
        return compare(left, right, operator);
    }

    private Object readField(IngestionContext context, String path) {
        try {
            BeanWrapperImpl wrapper = new BeanWrapperImpl(context);
            return wrapper.getPropertyValue(path);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean compare(Object left, Object right, String operator) {
        return switch (operator.toLowerCase()) {
            case "ne" -> !Objects.equals(normalize(left), normalize(right));
            case "in" -> in(left, right);
            case "contains" -> contains(left, right);
            case "regex" -> regex(left, right);
            case "gt" -> compareNumbers(left, right, result -> result > 0);
            case "gte" -> compareNumbers(left, right, result -> result >= 0);
            case "lt" -> compareNumbers(left, right, result -> result < 0);
            case "lte" -> compareNumbers(left, right, result -> result <= 0);
            case "exists" -> left != null;
            case "not_exists" -> left == null;
            default -> Objects.equals(normalize(left), normalize(right));
        };
    }

    private boolean in(Object left, Object right) {
        if (right instanceof List<?> list) return list.contains(left);
        if (left instanceof List<?> list) return list.contains(right);
        return Objects.equals(normalize(left), normalize(right));
    }

    private boolean contains(Object left, Object right) {
        if (left == null || right == null) return false;
        if (left instanceof String ls) return ls.contains(String.valueOf(right));
        if (left instanceof List<?> list) return list.contains(right);
        return false;
    }

    private boolean regex(Object left, Object right) {
        if (left == null || right == null) return false;
        return String.valueOf(left).matches(String.valueOf(right));
    }

    private boolean compareNumbers(Object left, Object right, IntPredicate predicate) {
        Double l = toDouble(left);
        Double r = toDouble(right);
        if (l == null || r == null) return false;
        return predicate.test(Double.compare(l, r));
    }

    private Double toDouble(Object value) {
        Double number;
        if (value instanceof Number n) {
            number = n.doubleValue();
        } else {
            try {
                number = Double.parseDouble(String.valueOf(value));
            } catch (Exception e) {
                return null;
            }
        }
        return Double.isFinite(number) ? number : null;
    }

    private Object normalize(Object value) {
        if (value instanceof String s) return s.trim();
        return value;
    }

    private boolean evalSpel(IngestionContext context, String expression) {
        try {
            StandardEvaluationContext ctx = new StandardEvaluationContext(context);
            ctx.setVariable("ctx", context);
            Boolean result = parser.parseExpression(expression).getValue(ctx, Boolean.class);
            return Boolean.TRUE.equals(result);
        } catch (Exception e) {
            return false;
        }
    }
}
```

### 39. `ingestion/engine/NodeOutputExtractor.java`
```java
package org.example.testrag.ingestion.engine;

import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.ingestion.domain.context.DocumentSource;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 节点输出提取器：从 IngestionContext 里取各节点的输出摘要（仅摘要，不入完整实体） */
@Component
public class NodeOutputExtractor {

    public Map<String, Object> extract(IngestionContext context, NodeConfig config) {
        if (context == null || config == null) return Map.of();
        IngestionNodeType nodeType = resolveNodeType(config.getNodeType());
        if (nodeType == null) return genericOutput(context);
        return switch (nodeType) {
            case FETCHER -> fetcherOutput(context);
            case PARSER -> parserOutput(context);
            case ENHANCER -> enhancerOutput(context);
            case CHUNKER -> chunkerOutput(context);
            case ENRICHER -> enricherOutput(context);
            case INDEXER -> indexerOutput(context, config);
        };
    }

    private Map<String, Object> fetcherOutput(IngestionContext context) {
        Map<String, Object> output = new LinkedHashMap<>();
        DocumentSource source = context.getSource();
        if (source != null) {
            Map<String, Object> sourceView = new LinkedHashMap<>();
            sourceView.put("type", source.getType() == null ? null : source.getType().getValue());
            sourceView.put("location", source.getLocation());
            sourceView.put("fileName", source.getFileName());
            output.put("source", sourceView);
        }
        output.put("mimeType", context.getMimeType());
        byte[] raw = context.getRawBytes();
        if (raw != null) output.put("rawBytesLength", raw.length);
        return output;
    }

    private Map<String, Object> parserOutput(IngestionContext context) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("mimeType", context.getMimeType());
        output.put("rawText", context.getRawText());
        List<Block> blocks = context.getDocument() == null || context.getDocument().getBlocks() == null
                ? List.of()
                : context.getDocument().getBlocks();
        output.put("blockCount", blocks.size());
        output.put("blockTypes", countByType(blocks));
        return output;
    }

    private static Map<String, Long> countByType(List<Block> blocks) {
        return blocks.stream().collect(Collectors.groupingBy(
                block -> block.getClass().getSimpleName(),
                LinkedHashMap::new,
                Collectors.counting()));
    }

    private Map<String, Object> enhancerOutput(IngestionContext context) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("enhancedText", context.getEnhancedText());
        output.put("keywords", context.getKeywords());
        output.put("questions", context.getQuestions());
        output.put("metadata", context.getMetadata());
        return output;
    }

    private Map<String, Object> chunkerOutput(IngestionContext context) {
        return chunkSummary(safeChunks(context));
    }

    private Map<String, Object> enricherOutput(IngestionContext context) {
        List<EmbeddedChunk> chunks = safeChunks(context);
        Map<String, Object> output = chunkSummary(chunks);
        output.put("extraKeys", collectExtraKeys(chunks));
        return output;
    }

    private Map<String, Object> indexerOutput(IngestionContext context, NodeConfig config) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("settings", config.getSettings());
        output.putAll(chunkSummary(safeChunks(context)));
        return output;
    }

    private static Map<String, Object> chunkSummary(List<EmbeddedChunk> chunks) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("chunkCount", chunks.size());
        summary.put("totalChars", chunks.stream()
                .mapToInt(chunk -> chunk.content() == null ? 0 : chunk.content().length())
                .sum());
        summary.put("embeddingDim", chunks.isEmpty() ? 0 : chunks.get(0).dimension());
        return summary;
    }

    private static Set<String> collectExtraKeys(List<EmbeddedChunk> chunks) {
        return chunks.stream()
                .flatMap(chunk -> chunk.metadata().extras().keySet().stream())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static List<EmbeddedChunk> safeChunks(IngestionContext context) {
        if (context.getChunks() == null) return List.of();
        return context.getChunks().stream().filter(Objects::nonNull).toList();
    }

    private Map<String, Object> genericOutput(IngestionContext context) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("mimeType", context.getMimeType());
        output.put("rawText", context.getRawText());
        output.put("enhancedText", context.getEnhancedText());
        output.put("keywords", context.getKeywords());
        output.put("questions", context.getQuestions());
        output.put("metadata", context.getMetadata());
        output.putAll(chunkSummary(safeChunks(context)));
        return output;
    }

    private IngestionNodeType resolveNodeType(String nodeType) {
        if (nodeType == null || nodeType.isBlank()) return null;
        try {
            return IngestionNodeType.fromValue(nodeType);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
```

---

**Part 1/3 结束。请继续执行 Part 2/3。**
