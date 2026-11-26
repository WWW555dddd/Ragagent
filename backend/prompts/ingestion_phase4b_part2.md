# Phase 4b 执行提示词 — Part 2/3

> 接上 Part 1/3 的批次 1-6，本文件包含批次 7-12（node / strategy / service / controller / vo / request）。请先完成 Part 1 的全部文件，再执行本文件。

---

## §4 批次 7：node（7 文件）

### 40. `ingestion/node/IngestionNode.java`
```java
package org.example.testrag.ingestion.node;

import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.result.NodeResult;

/** 摄取节点接口 */
public interface IngestionNode {

    /** 获取节点类型标识 */
    String getNodeType();

    /** 执行节点具体逻辑 */
    NodeResult execute(IngestionContext context, NodeConfig config);
}
```

### 41. `ingestion/node/FetcherNode.java`
```java
package org.example.testrag.ingestion.node;

import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.ingestion.domain.context.DocumentSource;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.enums.SourceType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.result.NodeResult;
import org.example.testrag.ingestion.strategy.fetcher.DocumentFetcher;
import org.example.testrag.ingestion.strategy.fetcher.FetchResult;
import org.example.testrag.core.parser.mime.MimeTypeDetector;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 文档获取节点：按 SourceType 路由至具体 DocumentFetcher */
@Component
public class FetcherNode implements IngestionNode {

    private final Map<SourceType, DocumentFetcher> fetchers;

    public FetcherNode(List<DocumentFetcher> fetchers) {
        this.fetchers = fetchers.stream()
                .collect(Collectors.toMap(DocumentFetcher::supportedType, Function.identity()));
    }

    @Override
    public String getNodeType() {
        return IngestionNodeType.FETCHER.getValue();
    }

    @Override
    public NodeResult execute(IngestionContext context, NodeConfig config) {
        if (context.getRawBytes() != null && context.getRawBytes().length > 0) {
            if (!StringUtils.hasText(context.getMimeType())) {
                String fileName = context.getSource() == null ? null : context.getSource().getFileName();
                context.setMimeType(MimeTypeDetector.detect(context.getRawBytes(), fileName));
            }
            return NodeResult.ok("已跳过获取器：原始字节已存在");
        }

        DocumentSource source = context.getSource();
        if (source == null || source.getType() == null) {
            return NodeResult.fail(new ClientException("文档来源不能为空"));
        }

        DocumentFetcher fetcher = fetchers.get(source.getType());
        if (fetcher == null) {
            return NodeResult.fail(new ClientException("不支持的来源类型: " + source.getType()));
        }

        FetchResult result = fetcher.fetch(source);
        context.setRawBytes(result.content());
        if (StringUtils.hasText(result.mimeType())) {
            context.setMimeType(result.mimeType());
        }
        if (StringUtils.hasText(result.fileName())) {
            source.setFileName(result.fileName());
        }
        return NodeResult.ok("已获取 " + (result.content() == null ? 0 : result.content().length) + " 字节");
    }
}
```

### 42. `ingestion/node/ParserNode.java`
```java
package org.example.testrag.ingestion.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.core.parser.BlockTextRenderer;
import org.example.testrag.core.parser.DocumentParser;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.core.parser.registry.ParseProfile;
import org.example.testrag.core.parser.registry.ParserRegistry;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.context.StructuredDocument;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.result.NodeResult;
import org.example.testrag.ingestion.domain.settings.ParserSettings;
import org.example.testrag.core.parser.mime.MimeTypeDetector;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 文档解析节点：字节流 → 结构化 Block 列表 */
@Component
public class ParserNode implements IngestionNode {

    private final ObjectMapper objectMapper;
    private final ParserRegistry parserRegistry;

    public ParserNode(ObjectMapper objectMapper, ParserRegistry parserRegistry) {
        this.objectMapper = objectMapper;
        this.parserRegistry = parserRegistry;
    }

    @Override
    public String getNodeType() {
        return IngestionNodeType.PARSER.getValue();
    }

    @Override
    public NodeResult execute(IngestionContext context, NodeConfig config) {
        if (context.getRawBytes() == null || context.getRawBytes().length == 0) {
            return NodeResult.fail(new ClientException("解析器缺少原始字节"));
        }

        String mimeType = context.getMimeType();
        if (!StringUtils.hasText(mimeType)) {
            String fileName = context.getSource() == null ? null : context.getSource().getFileName();
            mimeType = MimeTypeDetector.detect(context.getRawBytes(), fileName);
            context.setMimeType(mimeType);
        }

        ParserSettings settings = parseSettings(config.getSettings());
        String fileName = context.getSource() == null ? null : context.getSource().getFileName();
        validateMimeType(settings, mimeType, fileName);
        ParserSettings.ParserRule rule = matchRule(settings, mimeType, fileName);

        DocumentParser parser = parserRegistry.find(mimeType, ParseProfile.defaultProfile()).orElse(null);
        if (parser == null) {
            return NodeResult.fail(new ClientException(
                    "未找到 MIME [" + mimeType + "] 对应的解析器,fileName=" + fileName));
        }

        Map<String, Object> ruleOptions = rule == null ? null : rule.getOptions();
        Map<String, Object> options = new HashMap<>(ruleOptions != null ? ruleOptions : Collections.emptyMap());

        if (StringUtils.hasText(fileName) && !options.containsKey("sourceFile")) {
            options.put("sourceFile", fileName);
        }
        if (StringUtils.hasText(context.getTaskId()) && !options.containsKey("documentId")) {
            options.put("documentId", context.getTaskId());
        }

        ParsedDocument parsed = parser.parseStructured(context.getRawBytes(), mimeType, options);
        List<Block> blocks = parsed.blocks() == null ? List.of() : parsed.blocks();

        String renderedText = BlockTextRenderer.render(blocks);
        context.setRawText(renderedText);

        StructuredDocument document = StructuredDocument.builder()
                .text(renderedText)
                .blocks(blocks)
                .metadata(parsed.metadata())
                .build();
        context.setDocument(document);

        return NodeResult.ok(String.format("解析器=%s, blocks=%d, 文本长度=%d",
                parser.getParserType(), blocks.size(), renderedText.length()));
    }

    private void validateMimeType(ParserSettings settings, String mimeType, String fileName) {
        if (settings == null || settings.getRules() == null || settings.getRules().isEmpty()) return;
        String resolvedType = resolveType(mimeType, fileName);
        boolean hasMatch = false;
        for (ParserSettings.ParserRule rule : settings.getRules()) {
            if (rule == null || !StringUtils.hasText(rule.getMimeType())) continue;
            String configured = normalizeType(rule.getMimeType());
            if (!StringUtils.hasText(configured)) continue;
            if ("ALL".equals(configured) || configured.equalsIgnoreCase(resolvedType)) {
                hasMatch = true;
                break;
            }
        }
        if (!hasMatch) {
            List<String> allowedTypes = settings.getRules().stream()
                    .filter(rule -> rule != null && StringUtils.hasText(rule.getMimeType()))
                    .map(rule -> normalizeType(rule.getMimeType()))
                    .filter(StringUtils::hasText)
                    .distinct()
                    .toList();
            throw new ClientException(
                    String.format("文件类型不符合要求。当前文件类型: %s，允许的类型: %s", resolvedType, String.join(", ", allowedTypes)));
        }
    }

    private ParserSettings parseSettings(JsonNode node) {
        if (node == null || node.isNull()) {
            return ParserSettings.builder().rules(List.of()).build();
        }
        return objectMapper.convertValue(node, ParserSettings.class);
    }

    private ParserSettings.ParserRule matchRule(ParserSettings settings, String mimeType, String fileName) {
        if (settings == null || settings.getRules() == null || settings.getRules().isEmpty()) return null;
        String resolvedType = resolveType(mimeType, fileName);
        for (ParserSettings.ParserRule rule : settings.getRules()) {
            if (rule == null || !StringUtils.hasText(rule.getMimeType())) continue;
            String configured = normalizeType(rule.getMimeType());
            if (!StringUtils.hasText(configured)) continue;
            if ("ALL".equals(configured) || configured.equalsIgnoreCase(resolvedType)) return rule;
        }
        return null;
    }

    private String resolveType(String mimeType, String fileName) {
        String byName = resolveTypeByName(fileName);
        if (StringUtils.hasText(byName)) return byName;
        if (!StringUtils.hasText(mimeType)) return "UNKNOWN";
        String lower = mimeType.trim().toLowerCase();
        if (lower.contains("pdf")) return "PDF";
        if (lower.contains("markdown")) return "MARKDOWN";
        if (lower.contains("word") || lower.contains("msword") || lower.contains("wordprocessingml")) return "WORD";
        if (lower.contains("excel") || lower.contains("spreadsheetml")) return "EXCEL";
        if (lower.contains("powerpoint") || lower.contains("presentation")) return "PPT";
        if (lower.startsWith("image/")) return "IMAGE";
        if (lower.startsWith("text/")) return "TEXT";
        return "UNKNOWN";
    }

    private String resolveTypeByName(String fileName) {
        if (!StringUtils.hasText(fileName)) return null;
        String lower = fileName.toLowerCase();
        if (lower.endsWith(".pdf")) return "PDF";
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) return "MARKDOWN";
        if (lower.endsWith(".doc") || lower.endsWith(".docx")) return "WORD";
        if (lower.endsWith(".xls") || lower.endsWith(".xlsx")) return "EXCEL";
        if (lower.endsWith(".ppt") || lower.endsWith(".pptx")) return "PPT";
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".gif") || lower.endsWith(".bmp") || lower.endsWith(".webp")) return "IMAGE";
        if (lower.endsWith(".txt")) return "TEXT";
        return null;
    }

    private String normalizeType(String raw) {
        if (!StringUtils.hasText(raw)) return null;
        String value = raw.trim().toUpperCase();
        return switch (value) {
            case "*", "ALL", "DEFAULT" -> "ALL";
            case "MD", "MARKDOWN" -> "MARKDOWN";
            case "DOC", "DOCX", "WORD" -> "WORD";
            case "XLS", "XLSX", "EXCEL" -> "EXCEL";
            case "PPT", "PPTX", "POWERPOINT" -> "PPT";
            case "TXT", "TEXT" -> "TEXT";
            case "PNG", "JPG", "JPEG", "GIF", "BMP", "WEBP", "IMAGE", "IMG" -> "IMAGE";
            case "PDF" -> "PDF";
            default -> value;
        };
    }
}
```

### 43. `ingestion/node/ChunkerNode.java`
```java
package org.example.testrag.ingestion.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.core.chunk.ChunkingService;
import org.example.testrag.core.chunk.model.Chunk;
import org.example.testrag.knowledge.ingestion.ChunkBudget;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.core.ingest.VectorTarget;
import org.example.testrag.core.ingest.embed.ChunkEmbeddingService;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.result.NodeResult;
import org.example.testrag.ingestion.domain.settings.ChunkerSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 分块节点：Block 列表 → 切分 → 向量化 */
@Component
@RequiredArgsConstructor
public class ChunkerNode implements IngestionNode {

    /** 不分块哨兵：前端约定 -1，整文档预算 */
    private static final int WHOLE_DOCUMENT_SENTINEL = -1;

    private final ObjectMapper objectMapper;
    private final ChunkEmbeddingService chunkEmbeddingService;
    private final ChunkingService chunkingService;

    @Override
    public String getNodeType() {
        return IngestionNodeType.CHUNKER.getValue();
    }

    @Override
    public NodeResult execute(IngestionContext context, NodeConfig config) {
        VectorTarget target = context.getVectorTarget();
        if (target == null) {
            return NodeResult.fail(new ClientException("分块节点缺少向量落点（分区 / 嵌入模型 / 维度）"));
        }

        List<Block> blocks = context.getDocument() == null ? null : context.getDocument().getBlocks();
        List<Chunk> chunks = chunkingService.chunk(blocks, toBudget(parseSettings(config.getSettings())));
        if (chunks.isEmpty()) {
            return NodeResult.fail(new ClientException("分块结果为空"));
        }

        List<EmbeddedChunk> embedded = chunkEmbeddingService.embed(chunks, target);
        context.setChunks(embedded);
        return NodeResult.ok("已分块 " + embedded.size() + " 段");
    }

    private ChunkerSettings parseSettings(JsonNode node) {
        ChunkerSettings settings = objectMapper.convertValue(node, ChunkerSettings.class);
        return settings == null ? ChunkerSettings.builder().build() : settings;
    }

    private ChunkBudget toBudget(ChunkerSettings settings) {
        Integer chunkSize = settings.getChunkSize();
        if (chunkSize != null && chunkSize == WHOLE_DOCUMENT_SENTINEL) {
            return ChunkBudget.wholeDocument();
        }
        ChunkBudget defaults = ChunkBudget.defaults();
        int maxChars = chunkSize != null && chunkSize > 0 ? chunkSize : defaults.maxChars();
        int overlap = settings.getOverlapSize() != null && settings.getOverlapSize() >= 0
                ? settings.getOverlapSize()
                : ChunkBudget.defaultOverlapFor(maxChars);
        if (overlap >= maxChars) overlap = Math.max(0, maxChars - 1);
        int rowsPerChunk = settings.getRowsPerChunk() != null && settings.getRowsPerChunk() > 0
                ? settings.getRowsPerChunk()
                : defaults.rowsPerChunk();
        return new ChunkBudget(maxChars, overlap, rowsPerChunk);
    }
}
```

### 44. `ingestion/node/EnhancerNode.java`
```java
package org.example.testrag.ingestion.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.enums.EnhanceType;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.result.NodeResult;
import org.example.testrag.ingestion.domain.settings.EnhancerSettings;
import org.example.testrag.ingestion.prompt.EnhancerPromptManager;
import org.example.testrag.ingestion.util.JsonResponseParser;
import org.example.testrag.ingestion.util.PromptTemplateRenderer;
import org.example.testrag.rag.infra.chat.LLMService;
import org.example.testrag.rag.infra.enums.Tier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 文档级增强节点：调 LLM 做上下文增强 / 关键词 / 问题 / 元数据 */
@Component
public class EnhancerNode implements IngestionNode {

    private final ObjectMapper objectMapper;
    private final LLMService llmService;

    public EnhancerNode(ObjectMapper objectMapper, LLMService llmService) {
        this.objectMapper = objectMapper;
        this.llmService = llmService;
    }

    @Override
    public String getNodeType() {
        return IngestionNodeType.ENHANCER.getValue();
    }

    @Override
    public NodeResult execute(IngestionContext context, NodeConfig config) {
        EnhancerSettings settings = parseSettings(config.getSettings());
        if (settings.getTasks() == null || settings.getTasks().isEmpty()) {
            return NodeResult.ok("未配置增强任务");
        }
        if (context.getMetadata() == null) {
            context.setMetadata(new HashMap<>());
        }

        for (EnhancerSettings.EnhanceTask task : settings.getTasks()) {
            if (task == null || task.getType() == null) continue;
            EnhanceType type = task.getType();
            String input = resolveInputText(context, type);
            if (!StringUtils.hasText(input)) continue;

            String systemPrompt = StringUtils.hasText(task.getSystemPrompt())
                    ? task.getSystemPrompt()
                    : EnhancerPromptManager.systemPrompt(type);
            String userPrompt = buildUserPrompt(task.getUserPromptTemplate(), input, context);

            ChatRequest request = ChatRequest.builder()
                    .messages(List.of(
                            ChatMessage.system(systemPrompt == null ? "" : systemPrompt),
                            ChatMessage.user(userPrompt)
                    ))
                    .build();
            String response = llmService.chat(request, Tier.FAST, settings.getModelId());
            applyTaskResult(context, type, response);
        }
        return NodeResult.ok("增强完成");
    }

    private EnhancerSettings parseSettings(JsonNode node) {
        if (node == null || node.isNull()) {
            return EnhancerSettings.builder().tasks(List.of()).build();
        }
        return objectMapper.convertValue(node, EnhancerSettings.class);
    }

    private String resolveInputText(IngestionContext context, EnhanceType type) {
        if (type == EnhanceType.CONTEXT_ENHANCE) return context.getRawText();
        if (StringUtils.hasText(context.getEnhancedText())) return context.getEnhancedText();
        return context.getRawText();
    }

    private String buildUserPrompt(String template, String input, IngestionContext context) {
        if (!StringUtils.hasText(template)) return input;
        Map<String, Object> vars = new HashMap<>();
        vars.put("text", input);
        vars.put("content", input);
        vars.put("mimeType", context.getMimeType());
        vars.put("taskId", context.getTaskId());
        vars.put("pipelineId", context.getPipelineId());
        return PromptTemplateRenderer.render(template, vars);
    }

    private void applyTaskResult(IngestionContext context, EnhanceType type, String response) {
        switch (type) {
            case CONTEXT_ENHANCE -> context.setEnhancedText(StringUtils.hasText(response) ? response.trim() : response);
            case KEYWORDS -> context.setKeywords(JsonResponseParser.parseStringList(response));
            case QUESTIONS -> context.setQuestions(JsonResponseParser.parseStringList(response));
            case METADATA -> context.getMetadata().putAll(JsonResponseParser.parseObject(response));
            default -> {}
        }
    }
}
```

### 45. `ingestion/node/EnricherNode.java`
```java
package org.example.testrag.ingestion.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.enums.ChunkEnrichType;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.result.NodeResult;
import org.example.testrag.ingestion.domain.settings.EnricherSettings;
import org.example.testrag.ingestion.prompt.EnricherPromptManager;
import org.example.testrag.ingestion.util.JsonResponseParser;
import org.example.testrag.ingestion.util.PromptTemplateRenderer;
import org.example.testrag.rag.infra.chat.LLMService;
import org.example.testrag.rag.infra.enums.Tier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 分块级富集节点：对每个 EmbeddedChunk 调 LLM 做关键词 / 摘要 / 元数据 */
@Component
public class EnricherNode implements IngestionNode {

    private final ObjectMapper objectMapper;
    private final LLMService llmService;

    public EnricherNode(ObjectMapper objectMapper, LLMService llmService) {
        this.objectMapper = objectMapper;
        this.llmService = llmService;
    }

    @Override
    public String getNodeType() {
        return IngestionNodeType.ENRICHER.getValue();
    }

    @Override
    public NodeResult execute(IngestionContext context, NodeConfig config) {
        List<EmbeddedChunk> chunks = context.getChunks();
        if (chunks == null || chunks.isEmpty()) {
            return NodeResult.ok("No chunks to enrich");
        }
        EnricherSettings settings = parseSettings(config.getSettings());
        if (settings.getTasks() == null || settings.getTasks().isEmpty()) {
            return NodeResult.ok("No enricher tasks configured");
        }
        boolean attachMetadata = settings.getAttachDocumentMetadata() == null || settings.getAttachDocumentMetadata();

        List<EmbeddedChunk> enriched = new ArrayList<>(chunks.size());
        for (EmbeddedChunk chunk : chunks) {
            if (chunk == null || !StringUtils.hasText(chunk.content())) {
                if (chunk != null) enriched.add(chunk);
                continue;
            }
            Map<String, Object> extras = new HashMap<>();
            if (attachMetadata && context.getMetadata() != null) {
                extras.putAll(context.getMetadata());
            }
            for (EnricherSettings.ChunkEnrichTask task : settings.getTasks()) {
                if (task == null || task.getType() == null) continue;
                ChunkEnrichType type = task.getType();
                String systemPrompt = StringUtils.hasText(task.getSystemPrompt())
                        ? task.getSystemPrompt()
                        : EnricherPromptManager.systemPrompt(type);
                String userPrompt = buildUserPrompt(task.getUserPromptTemplate(), chunk, context);
                ChatRequest request = ChatRequest.builder()
                        .messages(List.of(
                                ChatMessage.system(systemPrompt == null ? "" : systemPrompt),
                                ChatMessage.user(userPrompt)
                        ))
                        .build();
                String response = llmService.chat(request, Tier.FAST, settings.getModelId());
                applyResult(extras, type, response);
            }
            enriched.add(extras.isEmpty()
                    ? chunk
                    : new EmbeddedChunk(chunk.chunk().withMetadata(chunk.metadata().withExtras(extras)), chunk.embedding()));
        }
        context.setChunks(enriched);
        return NodeResult.ok("Enricher completed");
    }

    private EnricherSettings parseSettings(JsonNode node) {
        if (node == null || node.isNull()) {
            return EnricherSettings.builder().tasks(List.of()).build();
        }
        return objectMapper.convertValue(node, EnricherSettings.class);
    }

    private String buildUserPrompt(String template, EmbeddedChunk chunk, IngestionContext context) {
        String input = chunk.content();
        if (!StringUtils.hasText(template)) return input;
        Map<String, Object> vars = new HashMap<>();
        vars.put("text", input);
        vars.put("content", input);
        vars.put("chunkIndex", chunk.index());
        vars.put("taskId", context.getTaskId());
        vars.put("pipelineId", context.getPipelineId());
        return PromptTemplateRenderer.render(template, vars);
    }

    private void applyResult(Map<String, Object> extras, ChunkEnrichType type, String response) {
        switch (type) {
            case KEYWORDS -> extras.put("keywords", JsonResponseParser.parseStringList(response));
            case SUMMARY -> extras.put("summary", StringUtils.hasText(response) ? response.trim() : response);
            case METADATA -> extras.putAll(JsonResponseParser.parseObject(response));
            default -> {}
        }
    }
}
```

### 46. `ingestion/node/IndexerNode.java`
```java
package org.example.testrag.ingestion.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.core.chunk.model.EmbeddedChunk;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.ingestion.domain.context.DocumentSource;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.result.NodeResult;
import org.example.testrag.ingestion.domain.settings.IndexerSettings;
import org.example.testrag.config.RagDefaultProperties;
import org.example.testrag.rag.core.vector.VectorSpaceId;
import org.example.testrag.rag.core.vector.VectorSpaceSpec;
import org.example.testrag.rag.core.vector.VectorStoreAdmin;
import org.example.testrag.rag.core.vector.VectorStoreService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 索引节点：把已向量化的块写入向量存储 */
@Slf4j
@Component
public class IndexerNode implements IngestionNode {

    private final ObjectMapper objectMapper;
    private final VectorStoreAdmin vectorStoreAdmin;
    private final VectorStoreService vectorStoreService;
    private final RagDefaultProperties ragDefaultProperties;

    public IndexerNode(ObjectMapper objectMapper,
                       VectorStoreAdmin vectorStoreAdmin,
                       VectorStoreService vectorStoreService,
                       RagDefaultProperties ragDefaultProperties) {
        this.objectMapper = objectMapper;
        this.vectorStoreAdmin = vectorStoreAdmin;
        this.vectorStoreService = vectorStoreService;
        this.ragDefaultProperties = ragDefaultProperties;
    }

    @Override
    public String getNodeType() {
        return IngestionNodeType.INDEXER.getValue();
    }

    @Override
    public NodeResult execute(IngestionContext context, NodeConfig config) {
        List<EmbeddedChunk> chunks = context.getChunks();
        if (chunks == null || chunks.isEmpty()) {
            return NodeResult.fail(new ClientException("没有可索引的分块"));
        }
        IndexerSettings settings = parseSettings(config.getSettings());
        String partition = resolvePartition(context);
        if (!StringUtils.hasText(partition)) {
            return NodeResult.fail(new ClientException("索引器需要指定集合名称"));
        }

        List<EmbeddedChunk> enriched = attachPipelineMetadata(context, chunks, settings.getMetadataFields());
        context.setChunks(enriched);

        if (context.isSkipIndexerWrite()) {
            return NodeResult.ok("已准备 " + enriched.size() + " 个分块（向量写入由调用方统一完成）");
        }

        ensureVectorSpace(partition);
        vectorStoreService.indexDocumentChunks(partition, context.getTaskId(), enriched);
        log.info("向量写入成功，集合={}，行数={}", partition, enriched.size());
        return NodeResult.ok("已写入 " + enriched.size() + " 个分块到集合 " + partition);
    }

    private IndexerSettings parseSettings(JsonNode node) {
        if (node == null || node.isNull()) {
            return IndexerSettings.builder().build();
        }
        return objectMapper.convertValue(node, IndexerSettings.class);
    }

    private String resolvePartition(IngestionContext context) {
        if (context.getVectorTarget() != null) return context.getVectorTarget().partition();
        if (context.getVectorSpaceId() != null && StringUtils.hasText(context.getVectorSpaceId().getLogicalName())) {
            return context.getVectorSpaceId().getLogicalName();
        }
        return ragDefaultProperties.getCollectionName();
    }

    private List<EmbeddedChunk> attachPipelineMetadata(IngestionContext context,
                                                       List<EmbeddedChunk> chunks,
                                                       List<String> metadataFields) {
        Map<String, Object> pipelineMetadata = new LinkedHashMap<>();
        putIfPresent(pipelineMetadata, "task_id", context.getTaskId());
        putIfPresent(pipelineMetadata, "pipeline_id", context.getPipelineId());
        DocumentSource source = context.getSource();
        if (source != null) {
            if (source.getType() != null) pipelineMetadata.put("source_type", source.getType().getValue());
            putIfPresent(pipelineMetadata, "source_location", source.getLocation());
        }
        if (context.getMetadata() != null) pipelineMetadata.putAll(context.getMetadata());
        if (metadataFields != null && !metadataFields.isEmpty()) {
            pipelineMetadata.keySet().retainAll(metadataFields);
        }
        if (pipelineMetadata.isEmpty()) return chunks;

        List<EmbeddedChunk> result = new ArrayList<>(chunks.size());
        for (EmbeddedChunk chunk : chunks) {
            result.add(new EmbeddedChunk(
                    chunk.chunk().withMetadata(chunk.metadata().withExtras(pipelineMetadata)),
                    chunk.embedding()));
        }
        return result;
    }

    private static void putIfPresent(Map<String, Object> map, String key, String value) {
        if (StringUtils.hasText(value)) map.put(key, value);
    }

    private void ensureVectorSpace(String partition) {
        VectorSpaceId spaceId = VectorSpaceId.builder().logicalName(partition).build();
        if (vectorStoreAdmin.vectorSpaceExists(spaceId)) return;
        vectorStoreAdmin.ensureVectorSpace(VectorSpaceSpec.builder()
                .spaceId(spaceId)
                .remark("RAG向量存储空间")
                .build());
    }
}
```

---

## §4 批次 8：strategy.fetcher（4 文件）

### 47. `ingestion/strategy/fetcher/DocumentFetcher.java`
```java
package org.example.testrag.ingestion.strategy.fetcher;

import org.example.testrag.ingestion.domain.context.DocumentSource;
import org.example.testrag.ingestion.domain.enums.SourceType;

/** 文档获取策略接口 */
public interface DocumentFetcher {

    /** 获取支持的源类型 */
    SourceType supportedType();

    /** 从给定源抓取文档 */
    FetchResult fetch(DocumentSource source);
}
```

### 48. `ingestion/strategy/fetcher/FetchResult.java`
```java
package org.example.testrag.ingestion.strategy.fetcher;

/** 抓取结果 record */
public record FetchResult(byte[] content, String mimeType, String fileName) {}
```

### 49. `ingestion/strategy/fetcher/HttpUrlFetcher.java`
```java
package org.example.testrag.ingestion.strategy.fetcher;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.ingestion.domain.context.DocumentSource;
import org.example.testrag.ingestion.domain.enums.SourceType;
import org.example.testrag.rag.infra.http.HttpClientHelper;
import org.example.testrag.core.parser.mime.MimeTypeDetector;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;

/** HTTP/HTTPS 链接文档获取器 */
@Component
@RequiredArgsConstructor
public class HttpUrlFetcher implements DocumentFetcher {

    private final HttpClientHelper httpClientHelper;

    @Override
    public SourceType supportedType() {
        return SourceType.URL;
    }

    @Override
    public FetchResult fetch(DocumentSource source) {
        String location = source.getLocation();
        if (!StringUtils.hasText(location)) {
            throw new ServiceException("链接地址不能为空");
        }
        Map<String, String> headers = buildHeaders(source.getCredentials());
        HttpClientHelper.HttpFetchResponse resp = httpClientHelper.get(location, headers);
        String fileName = StringUtils.hasText(source.getFileName()) ? source.getFileName() : resp.fileName();
        String contentType = normalizeContentType(resp.contentType());
        if (!StringUtils.hasText(contentType)) {
            contentType = MimeTypeDetector.detect(resp.body(), fileName);
        }
        return new FetchResult(resp.body(), contentType, fileName);
    }

    private Map<String, String> buildHeaders(Map<String, String> credentials) {
        if (credentials == null || credentials.isEmpty()) return Map.of();
        Map<String, String> headers = new HashMap<>();
        credentials.forEach((k, v) -> {
            if (!StringUtils.hasText(k) || v == null) return;
            if ("token".equalsIgnoreCase(k)) {
                headers.put("Authorization", "Bearer " + v);
            } else {
                headers.put(k, v);
            }
        });
        return headers;
    }

    private String normalizeContentType(String contentType) {
        if (!StringUtils.hasText(contentType)) return null;
        int idx = contentType.indexOf(';');
        return idx > 0 ? contentType.substring(0, idx).trim() : contentType.trim();
    }
}
```

### 50. `ingestion/strategy/fetcher/FeishuFetcher.java`
```java
package org.example.testrag.ingestion.strategy.fetcher;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.ingestion.domain.context.DocumentSource;
import org.example.testrag.ingestion.domain.enums.SourceType;
import org.example.testrag.rag.infra.http.HttpClientHelper;
import org.example.testrag.core.parser.mime.MimeTypeDetector;
import lombok.RequiredArgsConstructor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** 飞书文档抓取器：支持 docx 在线文档和二进制文件 */
@Component
@RequiredArgsConstructor
public class FeishuFetcher implements DocumentFetcher {

    private static final String TOKEN_URL = "https://open.feishu.cn/open-apis/auth/v3/tenant_access_token/internal/";
    private static final MediaType JSON_MEDIA = MediaType.parse("application/json");

    @Qualifier("syncHttpClient")
    private final OkHttpClient okHttpClient;
    private final HttpClientHelper httpClientHelper;

    @Override
    public SourceType supportedType() {
        return SourceType.FEISHU;
    }

    @Override
    public FetchResult fetch(DocumentSource source) {
        String location = source.getLocation();
        if (!StringUtils.hasText(location)) {
            throw new ServiceException("飞书文档地址不能为空");
        }

        String accessToken = resolveAccessToken(source.getCredentials());
        Map<String, String> headers = new HashMap<>();
        if (StringUtils.hasText(accessToken)) {
            headers.put("Authorization", "Bearer " + accessToken);
        }

        if (isDocxUrl(location)) {
            String docToken = extractDocToken(location);
            String apiUrl = "https://open.feishu.cn/open-apis/docx/v1/documents/" + docToken + "/raw_content";
            HttpClientHelper.HttpFetchResponse resp = httpClientHelper.get(apiUrl, headers);
            String content = extractDocxContent(resp.body());
            if (!StringUtils.hasText(content)) {
                content = new String(resp.body(), StandardCharsets.UTF_8);
            }
            String fileName = StringUtils.hasText(source.getFileName()) ? source.getFileName() : docToken + ".txt";
            return new FetchResult(content.getBytes(StandardCharsets.UTF_8), "text/plain", fileName);
        }

        HttpClientHelper.HttpFetchResponse resp = httpClientHelper.get(location, headers);
        String fileName = StringUtils.hasText(source.getFileName()) ? source.getFileName() : resp.fileName();
        String contentType = resp.contentType();
        if (!StringUtils.hasText(contentType)) {
            contentType = MimeTypeDetector.detect(resp.body(), fileName);
        }
        return new FetchResult(resp.body(), contentType, fileName);
    }

    private boolean isDocxUrl(String location) {
        return location.contains("/docx/") || location.contains("/docs/");
    }

    private String extractDocToken(String location) {
        String[] parts = location.split("/");
        for (int i = 0; i < parts.length; i++) {
            if ("docx".equalsIgnoreCase(parts[i]) || "docs".equalsIgnoreCase(parts[i])) {
                if (i + 1 < parts.length) {
                    String token = parts[i + 1];
                    int queryIndex = token.indexOf('?');
                    return queryIndex > 0 ? token.substring(0, queryIndex) : token;
                }
            }
        }
        throw new ServiceException("无法从飞书链接解析文档令牌: " + location);
    }

    private String resolveAccessToken(Map<String, String> credentials) {
        if (credentials == null) return null;
        String token = credentials.get("tenantAccessToken");
        if (!StringUtils.hasText(token)) token = credentials.get("accessToken");
        if (StringUtils.hasText(token)) return token;
        String appId = credentials.get("app_id");
        String appSecret = credentials.get("app_secret");
        if (!StringUtils.hasText(appId) || !StringUtils.hasText(appSecret)) return null;
        return requestTenantAccessToken(appId, appSecret);
    }

    private String requestTenantAccessToken(String appId, String appSecret) {
        try {
            JSONObject payload = new JSONObject();
            payload.set("app_id", appId);
            payload.set("app_secret", appSecret);
            Request request = new Request.Builder()
                    .url(TOKEN_URL)
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .build();
            try (Response response = okHttpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new ServiceException("飞书令牌请求失败: " + response.code());
                }
                String raw = response.body().string();
                JSONObject json = JSONUtil.parseObj(raw);
                if (json.containsKey("tenant_access_token")) {
                    return json.getStr("tenant_access_token");
                }
                return null;
            }
        } catch (Exception e) {
            throw new ServiceException("飞书令牌请求失败: " + e.getMessage());
        }
    }

    private String extractDocxContent(byte[] bytes) {
        try {
            JSONObject root = JSONUtil.parseObj(new String(bytes, StandardCharsets.UTF_8));
            if (root.containsKey("data")) {
                JSONObject data = root.getJSONObject("data");
                if (data.containsKey("content")) return data.getStr("content");
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
```

---

## §4 批次 9：service（4 文件）

### 51. `ingestion/service/IngestionPipelineService.java`
```java
package org.example.testrag.ingestion.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.example.testrag.ingestion.controller.request.IngestionPipelineCreateRequest;
import org.example.testrag.ingestion.controller.request.IngestionPipelineUpdateRequest;
import org.example.testrag.ingestion.controller.vo.IngestionPipelineVO;
import org.example.testrag.ingestion.domain.pipeline.PipelineDefinition;

/** 数据摄取管道服务接口 */
public interface IngestionPipelineService {

    IngestionPipelineVO create(IngestionPipelineCreateRequest request);

    IngestionPipelineVO update(String pipelineId, IngestionPipelineUpdateRequest request);

    IngestionPipelineVO get(String pipelineId);

    IPage<IngestionPipelineVO> page(Page<IngestionPipelineVO> page, String keyword);

    void delete(String pipelineId);

    PipelineDefinition getDefinition(String pipelineId);
}
```

### 52. `ingestion/service/IngestionTaskService.java`
```java
package org.example.testrag.ingestion.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.example.testrag.ingestion.controller.request.IngestionTaskCreateRequest;
import org.example.testrag.ingestion.controller.vo.IngestionTaskNodeVO;
import org.example.testrag.ingestion.controller.vo.IngestionTaskVO;
import org.example.testrag.ingestion.domain.result.IngestionResult;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** 摄取任务服务接口 */
public interface IngestionTaskService {

    IngestionResult execute(IngestionTaskCreateRequest request);

    IngestionResult upload(String pipelineId, MultipartFile file);

    IngestionTaskVO get(String taskId);

    IPage<IngestionTaskVO> page(Page<IngestionTaskVO> page, String status);

    List<IngestionTaskNodeVO> listNodes(String taskId);
}
```

### 53. `ingestion/service/impl/IngestionPipelineServiceImpl.java`
```java
package org.example.testrag.ingestion.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.lang.Assert;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.ingestion.controller.request.IngestionPipelineCreateRequest;
import org.example.testrag.ingestion.controller.request.IngestionPipelineNodeRequest;
import org.example.testrag.ingestion.controller.request.IngestionPipelineUpdateRequest;
import org.example.testrag.ingestion.controller.vo.IngestionPipelineNodeVO;
import org.example.testrag.ingestion.controller.vo.IngestionPipelineVO;
import org.example.testrag.ingestion.dao.entity.IngestionPipelineDO;
import org.example.testrag.ingestion.dao.entity.IngestionPipelineNodeDO;
import org.example.testrag.ingestion.dao.mapper.IngestionPipelineMapper;
import org.example.testrag.ingestion.dao.mapper.IngestionPipelineNodeMapper;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.pipeline.PipelineDefinition;
import org.example.testrag.ingestion.service.IngestionPipelineService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/** 管道业务逻辑实现 */
@Service
@RequiredArgsConstructor
public class IngestionPipelineServiceImpl implements IngestionPipelineService {

    private final IngestionPipelineMapper pipelineMapper;
    private final IngestionPipelineNodeMapper nodeMapper;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public IngestionPipelineVO create(IngestionPipelineCreateRequest request) {
        Assert.notNull(request, () -> new ClientException("请求不能为空"));
        IngestionPipelineDO pipeline = IngestionPipelineDO.builder()
                .name(request.getName())
                .description(request.getDescription())
                .createdBy(UserContext.getUsername())
                .updatedBy(UserContext.getUsername())
                .build();
        try {
            pipelineMapper.insert(pipeline);
        } catch (DuplicateKeyException dke) {
            throw new ClientException("流水线名称已存在");
        }
        upsertNodes(pipeline.getId(), request.getNodes());
        return toVO(pipeline, fetchNodes(pipeline.getId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public IngestionPipelineVO update(String pipelineId, IngestionPipelineUpdateRequest request) {
        IngestionPipelineDO pipeline = pipelineMapper.selectById(pipelineId);
        Assert.notNull(pipeline, () -> new ClientException("未找到流水线"));

        if (StringUtils.hasText(request.getName())) {
            pipeline.setName(request.getName());
        }
        if (request.getDescription() != null) {
            pipeline.setDescription(request.getDescription());
        }
        pipeline.setUpdatedBy(UserContext.getUsername());
        pipelineMapper.updateById(pipeline);

        if (request.getNodes() != null) {
            upsertNodes(pipeline.getId(), request.getNodes());
        }
        return toVO(pipelineMapper.selectById(pipelineId), fetchNodes(pipeline.getId()));
    }

    @Override
    public IngestionPipelineVO get(String pipelineId) {
        IngestionPipelineDO pipeline = pipelineMapper.selectById(pipelineId);
        Assert.notNull(pipeline, () -> new ClientException("未找到流水线"));
        return toVO(pipeline, fetchNodes(pipeline.getId()));
    }

    @Override
    public IPage<IngestionPipelineVO> page(Page<IngestionPipelineVO> page, String keyword) {
        Page<IngestionPipelineDO> mpPage = new Page<>(page.getCurrent(), page.getSize());
        LambdaQueryWrapper<IngestionPipelineDO> qw = new LambdaQueryWrapper<IngestionPipelineDO>()
                .eq(IngestionPipelineDO::getDeleted, 0)
                .like(StringUtils.hasText(keyword), IngestionPipelineDO::getName, keyword)
                .orderByDesc(IngestionPipelineDO::getUpdateTime);
        IPage<IngestionPipelineDO> result = pipelineMapper.selectPage(mpPage, qw);
        Page<IngestionPipelineVO> voPage = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        voPage.setRecords(result.getRecords().stream()
                .map(each -> toVO(each, fetchNodes(each.getId())))
                .toList());
        return voPage;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String pipelineId) {
        IngestionPipelineDO pipeline = pipelineMapper.selectById(pipelineId);
        Assert.notNull(pipeline, () -> new ClientException("未找到流水线"));
        pipeline.setDeleted(1);
        pipeline.setUpdatedBy(UserContext.getUsername());
        pipelineMapper.deleteById(pipeline);

        LambdaQueryWrapper<IngestionPipelineNodeDO> qw = new LambdaQueryWrapper<IngestionPipelineNodeDO>()
                .eq(IngestionPipelineNodeDO::getPipelineId, pipeline.getId());
        nodeMapper.delete(qw);
    }

    @Override
    public PipelineDefinition getDefinition(String pipelineId) {
        IngestionPipelineDO pipeline = pipelineMapper.selectById(pipelineId);
        Assert.notNull(pipeline, () -> new ClientException("未找到流水线"));

        List<NodeConfig> nodes = fetchNodes(pipeline.getId()).stream()
                .map(this::toNodeConfig)
                .toList();
        return PipelineDefinition.builder()
                .id(String.valueOf(pipeline.getId()))
                .name(pipeline.getName())
                .description(pipeline.getDescription())
                .nodes(nodes)
                .build();
    }

    private void upsertNodes(String pipelineId, List<IngestionPipelineNodeRequest> nodes) {
        if (nodes == null) return;
        nodeMapper.physicalDeleteByPipelineId(pipelineId);
        for (IngestionPipelineNodeRequest node : nodes) {
            if (node == null) continue;
            IngestionPipelineNodeDO entity = IngestionPipelineNodeDO.builder()
                    .pipelineId(pipelineId)
                    .nodeId(node.getNodeId())
                    .nodeType(normalizeNodeType(node.getNodeType()))
                    .nextNodeId(node.getNextNodeId())
                    .settingsJson(toJson(node.getSettings()))
                    .conditionJson(toJson(node.getCondition()))
                    .createdBy(UserContext.getUsername())
                    .updatedBy(UserContext.getUsername())
                    .build();
            nodeMapper.insert(entity);
        }
    }

    private List<IngestionPipelineNodeDO> fetchNodes(String pipelineId) {
        LambdaQueryWrapper<IngestionPipelineNodeDO> qw = new LambdaQueryWrapper<IngestionPipelineNodeDO>()
                .eq(IngestionPipelineNodeDO::getPipelineId, pipelineId)
                .eq(IngestionPipelineNodeDO::getDeleted, 0);
        return nodeMapper.selectList(qw);
    }

    private IngestionPipelineVO toVO(IngestionPipelineDO pipeline, List<IngestionPipelineNodeDO> nodes) {
        IngestionPipelineVO vo = BeanUtil.toBean(pipeline, IngestionPipelineVO.class);
        vo.setNodes(nodes.stream().map(this::toNodeVO).toList());
        return vo;
    }

    private IngestionPipelineNodeVO toNodeVO(IngestionPipelineNodeDO node) {
        IngestionPipelineNodeVO vo = BeanUtil.toBean(node, IngestionPipelineNodeVO.class);
        vo.setNodeType(normalizeNodeTypeForOutput(node.getNodeType()));
        vo.setSettings(parseJson(node.getSettingsJson()));
        vo.setCondition(parseJson(node.getConditionJson()));
        return vo;
    }

    private NodeConfig toNodeConfig(IngestionPipelineNodeDO node) {
        return NodeConfig.builder()
                .nodeId(node.getNodeId())
                .nodeType(normalizeNodeType(node.getNodeType()))
                .settings(parseJson(node.getSettingsJson()))
                .condition(parseJson(node.getConditionJson()))
                .nextNodeId(node.getNextNodeId())
                .build();
    }

    private String toJson(JsonNode node) {
        if (node == null || node.isNull()) return null;
        return node.toString();
    }

    private JsonNode parseJson(String raw) {
        if (!StringUtils.hasText(raw)) return null;
        try {
            return objectMapper.readTree(raw);
        } catch (Exception e) {
            return null;
        }
    }

    private String normalizeNodeType(String nodeType) {
        if (!StringUtils.hasText(nodeType)) return nodeType;
        try {
            return IngestionNodeType.fromValue(nodeType).getValue();
        } catch (IllegalArgumentException ex) {
            throw new ClientException("未知节点类型: " + nodeType);
        }
    }

    private String normalizeNodeTypeForOutput(String nodeType) {
        if (!StringUtils.hasText(nodeType)) return nodeType;
        try {
            return IngestionNodeType.fromValue(nodeType).getValue();
        } catch (IllegalArgumentException ex) {
            return nodeType;
        }
    }
}
```

### 54. `ingestion/service/impl/IngestionTaskServiceImpl.java`
```java
package org.example.testrag.ingestion.service.impl;

import cn.hutool.core.lang.Assert;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.ingestion.controller.request.DocumentSourceRequest;
import org.example.testrag.ingestion.controller.request.IngestionTaskCreateRequest;
import org.example.testrag.ingestion.controller.vo.IngestionTaskNodeVO;
import org.example.testrag.ingestion.controller.vo.IngestionTaskVO;
import org.example.testrag.ingestion.dao.entity.IngestionTaskDO;
import org.example.testrag.ingestion.dao.entity.IngestionTaskNodeDO;
import org.example.testrag.ingestion.dao.mapper.IngestionTaskMapper;
import org.example.testrag.ingestion.dao.mapper.IngestionTaskNodeMapper;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.ingestion.domain.context.DocumentSource;
import org.example.testrag.ingestion.domain.context.IngestionContext;
import org.example.testrag.ingestion.domain.context.NodeLog;
import org.example.testrag.ingestion.domain.enums.IngestionNodeType;
import org.example.testrag.ingestion.domain.enums.IngestionStatus;
import org.example.testrag.ingestion.domain.enums.SourceType;
import org.example.testrag.ingestion.domain.pipeline.NodeConfig;
import org.example.testrag.ingestion.domain.pipeline.PipelineDefinition;
import org.example.testrag.ingestion.domain.result.IngestionResult;
import org.example.testrag.ingestion.engine.IngestionEngine;
import org.example.testrag.core.parser.mime.MimeTypeDetector;
import org.example.testrag.rag.core.vector.VectorSpaceId;
import org.example.testrag.ingestion.service.IngestionPipelineService;
import org.example.testrag.ingestion.service.IngestionTaskService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 摄取任务服务实现 */
@Service
@RequiredArgsConstructor
public class IngestionTaskServiceImpl implements IngestionTaskService {

    private final IngestionEngine engine;
    private final IngestionPipelineService pipelineService;
    private final IngestionTaskMapper taskMapper;
    private final IngestionTaskNodeMapper taskNodeMapper;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public IngestionResult execute(IngestionTaskCreateRequest request) {
        Assert.notNull(request, () -> new ClientException("请求不能为空"));
        DocumentSource source = toSource(request.getSource());
        return executeInternal(request.getPipelineId(), source, null, null, request.getVectorSpaceId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public IngestionResult upload(String pipelineId, MultipartFile file) {
        Assert.notNull(file, () -> new ClientException("文件不能为空"));
        try {
            byte[] bytes = file.getBytes();
            String fileName = file.getOriginalFilename();
            if (!StringUtils.hasText(fileName)) fileName = "upload.bin";
            String mimeType = MimeTypeDetector.detect(bytes, fileName);
            DocumentSource source = DocumentSource.builder()
                    .type(SourceType.FILE)
                    .location(fileName)
                    .fileName(fileName)
                    .build();
            return executeInternal(pipelineId, source, bytes, mimeType, null);
        } catch (ClientException e) {
            throw e;
        } catch (Exception e) {
            throw new ClientException("读取上传文件失败: " + e.getMessage());
        }
    }

    @Override
    public IngestionTaskVO get(String taskId) {
        IngestionTaskDO task = taskMapper.selectById(taskId);
        Assert.notNull(task, () -> new ClientException("未找到任务"));
        return toVO(task);
    }

    @Override
    public IPage<IngestionTaskVO> page(Page<IngestionTaskVO> page, String status) {
        Page<IngestionTaskDO> mpPage = new Page<>(page.getCurrent(), page.getSize());
        String normalizedStatus = normalizeStatus(status);
        LambdaQueryWrapper<IngestionTaskDO> qw = new LambdaQueryWrapper<IngestionTaskDO>()
                .eq(IngestionTaskDO::getDeleted, 0)
                .eq(StringUtils.hasText(normalizedStatus), IngestionTaskDO::getStatus, normalizedStatus)
                .orderByDesc(IngestionTaskDO::getCreateTime);
        IPage<IngestionTaskDO> result = taskMapper.selectPage(mpPage, qw);
        Page<IngestionTaskVO> voPage = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        voPage.setRecords(result.getRecords().stream().map(this::toVO).toList());
        return voPage;
    }

    @Override
    public List<IngestionTaskNodeVO> listNodes(String taskId) {
        LambdaQueryWrapper<IngestionTaskNodeDO> qw = new LambdaQueryWrapper<IngestionTaskNodeDO>()
                .eq(IngestionTaskNodeDO::getDeleted, 0)
                .eq(IngestionTaskNodeDO::getTaskId, taskId)
                .orderByAsc(IngestionTaskNodeDO::getNodeOrder)
                .orderByAsc(IngestionTaskNodeDO::getId);
        return taskNodeMapper.selectList(qw).stream().map(this::toNodeVO).toList();
    }

    private IngestionResult executeInternal(String pipelineId,
                                            DocumentSource source,
                                            byte[] rawBytes,
                                            String mimeType,
                                            VectorSpaceId vectorSpaceId) {
        String resolvedPipelineId = resolvePipelineId(pipelineId);
        PipelineDefinition pipeline = pipelineService.getDefinition(resolvedPipelineId);

        IngestionTaskDO task = IngestionTaskDO.builder()
                .pipelineId(resolvedPipelineId)
                .sourceType(source.getType() == null ? null : source.getType().getValue())
                .sourceLocation(source.getLocation())
                .sourceFileName(source.getFileName())
                .status(IngestionStatus.RUNNING.getValue())
                .chunkCount(0)
                .startedAt(new Date())
                .createdBy(UserContext.getUsername())
                .updatedBy(UserContext.getUsername())
                .build();
        taskMapper.insert(task);

        IngestionContext context = IngestionContext.builder()
                .taskId(String.valueOf(task.getId()))
                .pipelineId(resolvedPipelineId)
                .source(source)
                .rawBytes(rawBytes)
                .mimeType(mimeType)
                .vectorSpaceId(vectorSpaceId)
                .logs(new ArrayList<>())
                .build();

        IngestionContext result = engine.execute(pipeline, context);
        saveNodeLogs(task, pipeline, result.getLogs());
        updateTaskFromContext(task, result);

        return IngestionResult.builder()
                .taskId(result.getTaskId())
                .pipelineId(result.getPipelineId())
                .status(result.getStatus())
                .chunkCount(result.getChunks() == null ? 0 : result.getChunks().size())
                .message(result.getError() == null ? "OK" : result.getError().getMessage())
                .build();
    }

    private void updateTaskFromContext(IngestionTaskDO task, IngestionContext context) {
        task.setStatus(context.getStatus() == null ? IngestionStatus.FAILED.getValue() : context.getStatus().getValue());
        task.setChunkCount(context.getChunks() == null ? 0 : context.getChunks().size());
        task.setErrorMessage(context.getError() == null ? null : context.getError().getMessage());
        task.setCompletedAt(new Date());
        task.setUpdatedBy(UserContext.getUsername());
        task.setLogsJson(writeJson(buildLogSummary(context.getLogs())));
        task.setMetadataJson(writeJson(buildTaskMetadata(context)));
        taskMapper.updateById(task);
    }

    private void saveNodeLogs(IngestionTaskDO task, PipelineDefinition pipeline, List<NodeLog> logs) {
        if (logs == null || logs.isEmpty()) return;
        Map<String, Integer> nodeOrderMap = buildNodeOrderMap(pipeline);
        for (NodeLog log : logs) {
            String status = resolveNodeStatus(log);
            String outputJson = truncateOutputJson(log.getOutput());
            IngestionTaskNodeDO nodeDO = IngestionTaskNodeDO.builder()
                    .taskId(task.getId())
                    .pipelineId(task.getPipelineId())
                    .nodeId(log.getNodeId())
                    .nodeType(log.getNodeType())
                    .nodeOrder(nodeOrderMap.getOrDefault(log.getNodeId(), 0))
                    .status(status)
                    .durationMs(log.getDurationMs())
                    .message(log.getMessage())
                    .errorMessage(log.getError())
                    .outputJson(outputJson)
                    .build();
            taskNodeMapper.insert(nodeDO);
        }
    }

    private Map<String, Integer> buildNodeOrderMap(PipelineDefinition pipeline) {
        Map<String, Integer> orderMap = new HashMap<>();
        if (pipeline == null || pipeline.getNodes() == null || pipeline.getNodes().isEmpty()) return orderMap;
        Map<String, NodeConfig> nodeMap = new LinkedHashMap<>();
        for (NodeConfig node : pipeline.getNodes()) {
            if (node == null || !StringUtils.hasText(node.getNodeId())) continue;
            nodeMap.putIfAbsent(node.getNodeId(), node);
        }
        if (nodeMap.isEmpty()) return orderMap;
        Set<String> referenced = new HashSet<>();
        for (NodeConfig node : nodeMap.values()) {
            if (StringUtils.hasText(node.getNextNodeId())) referenced.add(node.getNextNodeId());
        }
        int order = 1;
        Set<String> visited = new HashSet<>();
        for (String nodeId : nodeMap.keySet()) {
            if (referenced.contains(nodeId)) continue;
            String current = nodeId;
            while (StringUtils.hasText(current) && !visited.contains(current)) {
                orderMap.put(current, order++);
                visited.add(current);
                NodeConfig config = nodeMap.get(current);
                if (config == null) break;
                current = config.getNextNodeId();
            }
        }
        for (String nodeId : nodeMap.keySet()) {
            if (!visited.contains(nodeId)) orderMap.put(nodeId, order++);
        }
        return orderMap;
    }

    private String resolveNodeStatus(NodeLog log) {
        if (log == null) return "failed";
        if (!log.isSuccess()) return "failed";
        String message = log.getMessage();
        if (message != null && message.startsWith("Skipped:")) return "skipped";
        return "success";
    }

    private Map<String, Object> buildTaskMetadata(IngestionContext context) {
        Map<String, Object> data = new HashMap<>();
        if (context.getMetadata() != null) data.putAll(context.getMetadata());
        if (context.getKeywords() != null && !context.getKeywords().isEmpty()) data.put("keywords", context.getKeywords());
        if (context.getQuestions() != null && !context.getQuestions().isEmpty()) data.put("questions", context.getQuestions());
        return data;
    }

    private String resolvePipelineId(String pipelineId) {
        if (StringUtils.hasText(pipelineId)) return pipelineId;
        throw new ClientException("必须传流水线ID");
    }

    private String normalizeStatus(String status) {
        if (!StringUtils.hasText(status)) return status;
        try {
            return IngestionStatus.fromValue(status).getValue();
        } catch (IllegalArgumentException ex) {
            return status;
        }
    }

    private DocumentSource toSource(DocumentSourceRequest request) {
        Assert.notNull(request, () -> new ClientException("文档来源不能为空"));
        DocumentSource source = DocumentSource.builder()
                .type(request.getType())
                .location(request.getLocation())
                .fileName(request.getFileName())
                .credentials(request.getCredentials())
                .build();
        if (source.getType() == null) throw new ClientException("文档来源类型不能为空");
        return source;
    }

    private IngestionTaskVO toVO(IngestionTaskDO task) {
        return IngestionTaskVO.builder()
                .id(String.valueOf(task.getId()))
                .pipelineId(String.valueOf(task.getPipelineId()))
                .sourceType(normalizeSourceType(task.getSourceType()))
                .sourceLocation(task.getSourceLocation())
                .sourceFileName(task.getSourceFileName())
                .status(normalizeStatus(task.getStatus()))
                .chunkCount(task.getChunkCount())
                .errorMessage(task.getErrorMessage())
                .logs(readLogs(task.getLogsJson()))
                .metadata(readMap(task.getMetadataJson()))
                .startedAt(task.getStartedAt())
                .completedAt(task.getCompletedAt())
                .createdBy(task.getCreatedBy())
                .createTime(task.getCreateTime())
                .updateTime(task.getUpdateTime())
                .build();
    }

    private IngestionTaskNodeVO toNodeVO(IngestionTaskNodeDO node) {
        return IngestionTaskNodeVO.builder()
                .id(String.valueOf(node.getId()))
                .taskId(String.valueOf(node.getTaskId()))
                .pipelineId(String.valueOf(node.getPipelineId()))
                .nodeId(node.getNodeId())
                .nodeType(normalizeNodeType(node.getNodeType()))
                .nodeOrder(node.getNodeOrder())
                .status(normalizeNodeStatus(node.getStatus()))
                .durationMs(node.getDurationMs())
                .message(node.getMessage())
                .errorMessage(node.getErrorMessage())
                .output(readMap(node.getOutputJson()))
                .createTime(node.getCreateTime())
                .updateTime(node.getUpdateTime())
                .build();
    }

    private String writeJson(Object value) {
        if (value == null) return null;
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> readMap(String raw) {
        if (!StringUtils.hasText(raw)) return Map.of();
        try {
            Map<String, Object> value = objectMapper.readValue(raw, new TypeReference<Map<String, Object>>() {});
            return value == null ? Map.of() : value;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private List<NodeLog> buildLogSummary(List<NodeLog> logs) {
        if (logs == null) return List.of();
        return logs.stream()
                .map(log -> NodeLog.builder()
                        .nodeId(log.getNodeId())
                        .nodeType(log.getNodeType())
                        .message(log.getMessage())
                        .durationMs(log.getDurationMs())
                        .success(log.isSuccess())
                        .error(log.getError())
                        .output(null)
                        .build())
                .toList();
    }

    private List<NodeLog> readLogs(String raw) {
        if (!StringUtils.hasText(raw)) return List.of();
        try {
            return objectMapper.readValue(raw, new TypeReference<List<NodeLog>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private String normalizeSourceType(String sourceType) {
        if (!StringUtils.hasText(sourceType)) return sourceType;
        try {
            return SourceType.fromValue(sourceType).getValue();
        } catch (IllegalArgumentException ex) {
            return sourceType;
        }
    }

    private String normalizeNodeType(String nodeType) {
        if (!StringUtils.hasText(nodeType)) return nodeType;
        try {
            return IngestionNodeType.fromValue(nodeType).getValue();
        } catch (IllegalArgumentException ex) {
            return nodeType;
        }
    }

    private String normalizeNodeStatus(String status) {
        if (!StringUtils.hasText(status)) return status;
        return status.trim().toLowerCase().replace('-', '_');
    }

    /** 截断过大的输出 JSON（默认 1MB 上限） */
    private String truncateOutputJson(Object output) {
        if (output == null) return null;
        String json = writeJson(output);
        if (json == null) return null;
        int maxSize = 1024 * 1024;
        if (json.length() <= maxSize) return json;
        String truncated = json.substring(0, maxSize - 100);
        return truncated + "... [输出过大，已截断，原始大小: " + json.length() + " 字节]";
    }
}
```

---

## §4 批次 10：controller（2 文件）

### 55. `ingestion/controller/IngestionPipelineController.java`
```java
package org.example.testrag.ingestion.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.example.testrag.ingestion.controller.request.IngestionPipelineCreateRequest;
import org.example.testrag.ingestion.controller.request.IngestionPipelineUpdateRequest;
import org.example.testrag.ingestion.controller.vo.IngestionPipelineVO;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.ingestion.service.IngestionPipelineService;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 数据摄取管道控制层 */
@RestController
@RequiredArgsConstructor
@Validated
public class IngestionPipelineController {

    private final IngestionPipelineService pipelineService;

    @PostMapping("/ingestion/pipelines")
    public Result<IngestionPipelineVO> create(@RequestBody IngestionPipelineCreateRequest request) {
        return Results.success(pipelineService.create(request));
    }

    @PutMapping("/ingestion/pipelines/{id}")
    public Result<IngestionPipelineVO> update(@PathVariable String id,
                                              @RequestBody IngestionPipelineUpdateRequest request) {
        return Results.success(pipelineService.update(id, request));
    }

    @GetMapping("/ingestion/pipelines/{id}")
    public Result<IngestionPipelineVO> get(@PathVariable String id) {
        return Results.success(pipelineService.get(id));
    }

    @GetMapping("/ingestion/pipelines")
    public Result<IPage<IngestionPipelineVO>> page(@RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
                                                   @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
                                                   @RequestParam(value = "keyword", required = false) String keyword) {
        return Results.success(pipelineService.page(new Page<>(pageNo, pageSize), keyword));
    }

    @DeleteMapping("/ingestion/pipelines/{id}")
    public Result<Void> delete(@PathVariable String id) {
        pipelineService.delete(id);
        return Results.success();
    }
}
```

### 56. `ingestion/controller/IngestionTaskController.java`
```java
package org.example.testrag.ingestion.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.example.testrag.ingestion.controller.request.IngestionTaskCreateRequest;
import org.example.testrag.ingestion.controller.vo.IngestionTaskNodeVO;
import org.example.testrag.ingestion.controller.vo.IngestionTaskVO;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.ingestion.domain.result.IngestionResult;
import org.example.testrag.ingestion.service.IngestionTaskService;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** 摄取任务控制层 */
@RestController
@RequiredArgsConstructor
@Validated
public class IngestionTaskController {

    private final IngestionTaskService taskService;

    /** 创建并执行采集任务 */
    @PostMapping("/ingestion/tasks")
    public Result<IngestionResult> create(@RequestBody IngestionTaskCreateRequest request) {
        return Results.success(taskService.execute(request));
    }

    /** 上传文件并触发采集任务 */
    @SneakyThrows
    @PostMapping(value = "/ingestion/tasks/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<IngestionResult> upload(@RequestParam(value = "pipelineId") String pipelineId,
                                          @RequestPart("file") MultipartFile file) {
        return Results.success(taskService.upload(pipelineId, file));
    }

    @GetMapping("/ingestion/tasks/{id}")
    public Result<IngestionTaskVO> get(@PathVariable String id) {
        return Results.success(taskService.get(id));
    }

    @GetMapping("/ingestion/tasks/{id}/nodes")
    public Result<List<IngestionTaskNodeVO>> nodes(@PathVariable String id) {
        return Results.success(taskService.listNodes(id));
    }

    @GetMapping("/ingestion/tasks")
    public Result<IPage<IngestionTaskVO>> page(@RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
                                               @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
                                               @RequestParam(value = "status", required = false) String status) {
        return Results.success(taskService.page(new Page<>(pageNo, pageSize), status));
    }
}
```

---

## §4 批次 11：vo（4 文件）

### 57. `ingestion/controller/vo/IngestionPipelineVO.java`
```java
package org.example.testrag.ingestion.controller.vo;

import lombok.Data;

import java.util.Date;
import java.util.List;

/** 管道视图对象 */
@Data
public class IngestionPipelineVO {

    private String id;

    private String name;

    private String description;

    private String createdBy;

    private List<IngestionPipelineNodeVO> nodes;

    private Date createTime;

    private Date updateTime;
}
```

### 58. `ingestion/controller/vo/IngestionPipelineNodeVO.java`
```java
package org.example.testrag.ingestion.controller.vo;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

/** 管道节点视图对象 */
@Data
public class IngestionPipelineNodeVO {

    private String id;

    private String nodeId;

    private String nodeType;

    private JsonNode settings;

    private JsonNode condition;

    private String nextNodeId;
}
```

### 59. `ingestion/controller/vo/IngestionTaskVO.java`
```java
package org.example.testrag.ingestion.controller.vo;

import org.example.testrag.ingestion.domain.context.NodeLog;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;
import java.util.List;
import java.util.Map;

/** 摄取任务视图对象 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IngestionTaskVO {

    private String id;
    private String pipelineId;
    private String sourceType;
    private String sourceLocation;
    private String sourceFileName;
    private String status;
    private Integer chunkCount;
    private String errorMessage;
    private List<NodeLog> logs;
    private Map<String, Object> metadata;
    private Date startedAt;
    private Date completedAt;
    private String createdBy;
    private Date createTime;
    private Date updateTime;
}
```

### 60. `ingestion/controller/vo/IngestionTaskNodeVO.java`
```java
package org.example.testrag.ingestion.controller.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;
import java.util.Map;

/** 摄取任务节点视图对象 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IngestionTaskNodeVO {

    private String id;
    private String taskId;
    private String pipelineId;
    private String nodeId;
    private String nodeType;
    private Integer nodeOrder;
    private String status;
    private Long durationMs;
    private String message;
    private String errorMessage;
    private Map<String, Object> output;
    private Date createTime;
    private Date updateTime;
}
```

---

## §4 批次 12：request（5 文件）

### 61. `ingestion/controller/request/IngestionPipelineCreateRequest.java`
```java
package org.example.testrag.ingestion.controller.request;

import lombok.Data;

import java.util.List;

/** 管道创建请求 */
@Data
public class IngestionPipelineCreateRequest {

    private String name;

    private String description;

    private List<IngestionPipelineNodeRequest> nodes;
}
```

### 62. `ingestion/controller/request/IngestionPipelineUpdateRequest.java`
```java
package org.example.testrag.ingestion.controller.request;

import lombok.Data;

import java.util.List;

/** 管道更新请求 */
@Data
public class IngestionPipelineUpdateRequest {

    private String name;

    private String description;

    private List<IngestionPipelineNodeRequest> nodes;
}
```

### 63. `ingestion/controller/request/IngestionPipelineNodeRequest.java`
```java
package org.example.testrag.ingestion.controller.request;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

/** 管道节点请求 */
@Data
public class IngestionPipelineNodeRequest {

    private String nodeId;

    private String nodeType;

    private JsonNode settings;

    private JsonNode condition;

    private String nextNodeId;
}
```

### 64. `ingestion/controller/request/IngestionTaskCreateRequest.java`
```java
package org.example.testrag.ingestion.controller.request;

import org.example.testrag.rag.core.vector.VectorSpaceId;
import lombok.Data;

import java.util.Map;

/** 摄取任务创建请求 */
@Data
public class IngestionTaskCreateRequest {

    /** 执行本次摄取的管道ID */
    private String pipelineId;

    /** 文档源信息 */
    private DocumentSourceRequest source;

    /** 元数据信息 */
    private Map<String, Object> metadata;

    /** 向量空间ID（不指定则用默认） */
    private VectorSpaceId vectorSpaceId;
}
```

### 65. `ingestion/controller/request/DocumentSourceRequest.java`
```java
package org.example.testrag.ingestion.controller.request;

import org.example.testrag.ingestion.domain.enums.SourceType;
import lombok.Data;

import java.util.Map;

/** 文档源请求 */
@Data
public class DocumentSourceRequest {

    /** 文档源类型：file / url / feishu */
    private SourceType type;

    /** 访问位置 */
    private String location;

    /** 文件名 */
    private String fileName;

    /** 访问凭证（token / app_id / app_secret 等） */
    private Map<String, String> credentials;
}
```

---

**Part 2/3 结束。请继续执行 Part 3/3（DDL + 配置 + 验收 + 边界）。**
