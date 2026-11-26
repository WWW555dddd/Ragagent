

# 下一步 · 摄取配置编解码器（IngestionSpecCodec）完整复刻提示词

## 定位
这步是**功能10 update 的硬前置**——ragent 的 update 用 `ingestionSpecCodec.normalize()` 归一化 `ingestionSpec`，没有这套编解码器就没法完整复刻 update。本步完整移植 4 个文件（纯数据模型 + codec），**不依赖任何解析器框架，可 100% 完整不简化**。

## 不含 SchemaProvider（说明依赖坎）
`IngestionSpecSchemaProvider.describe()` + `GET /knowledge-base/docs/ingestion-spec-schema` 端点**不在本步**，原因：它的 `profileExtensions` 字段来自 `ParserRegistry.profileSensitiveMimeTypes()` + `DisplayType`，这俩属文档解析框架（阶段6.1），现在移植会牵出 Parser 接口、各格式解析器、MIME 注册一整套。两个后续选项（你定）：
- A. 硬编码档位扩展名做最小 schema 端点（算简化，但能立刻闭环功能6）
- B. 等解析器框架（阶段6.1）就绪后完整移植 schema provider（不简化）

本步先做 codec，解锁 update。

## 包名映射
| ragent 包 | testrag 包 |
|---|---|
| `com.nageoffer.ai.ragent.core.parser.registry.ParseProfile` | `org.example.testrag.knowledge.ingestion.ParseProfile` |
| `com.nageoffer.ai.ragent.core.chunk.model.ChunkBudget` | `org.example.testrag.knowledge.ingestion.ChunkBudget` |
| `com.example.testrag.knowledge.ingestion.IngestionSpec` | `org.example.testrag.knowledge.ingestion.IngestionSpec` |
| `com.nageoffer.ai.ragent.knowledge.support.IngestionSpecCodec` | `org.example.testrag.knowledge.ingestion.IngestionSpecCodec` |
| `framework.exception.ClientException` | `common.convention.exception.ClientException` |

四个文件同包 `org.example.testrag.knowledge.ingestion`，紧凑且自洽。

## 文件 1：ParseProfile.java（枚举，最底层，无依赖）

`knowledge/ingestion/ParseProfile.java`

```java
package org.example.testrag.knowledge.ingestion;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/**
 * 解析档位：愿意付多少成本换多少保真度，与格式（由 MIME 唯一确定）是两个正交维度
 * <p>
 * 枚举名是引擎侧的词，不是给用户看的词：界面上这两档叫"规整表格 / 复杂表格"，
 * 那份文案由 IngestionSpecSchemaProvider 单点下发
 */
public enum ParseProfile {

    /**
     * 快速档：本地解析器优先，零外部成本；也是全局兜底档，请求档位无匹配时回落到它，仍无则显式报错
     */
    FAST("fast"),

    /**
     * 保真档：付出外部服务成本换版面还原度，如 Excel 走 MinerU 版面解析
     */
    FIDELITY("fidelity");

    private final String code;

    ParseProfile(String code) {
        this.code = code;
    }

    @JsonValue
    public String getCode() {
        return code;
    }

    public static ParseProfile defaultProfile() {
        return FAST;
    }

    /**
     * 宽松解析：空值回落默认档，无法识别的取值直接报错而非静默兜底
     */
    @JsonCreator
    public static ParseProfile from(String code) {
        if (code == null || code.isBlank()) {
            return defaultProfile();
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (ParseProfile profile : values()) {
            if (profile.code.equals(normalized)) {
                return profile;
            }
        }
        throw new IllegalArgumentException("未知解析档位：" + code);
    }
}
```

**设计要点**：`@JsonValue`/`@JsonCreator` 让 JSON 序列化用 `fast`/`fidelity` 而非枚举名；`from()` 空值回落默认、未知值报错（不静默兜底，避免错档位静默生效）。

## 文件 2：ChunkBudget.java（record，构造期校验，无外部依赖）

`knowledge/ingestion/ChunkBudget.java`

```java
package org.example.testrag.knowledge.ingestion;

/**
 * 分块预算：用户唯一可配的分块自由度
 * <p>
 * 切法由文档结构唯一决定，用户只控制体量与冗余度；per-Block 的细粒度参数（列表项上限等）不对外暴露，
 * 保持为各 chunker 的内部常量
 *
 * @param overlapChars    相邻块重叠字符数，必须小于 maxChars
 * @param rowsPerChunk    表格类每块包含的数据行上限
 * @param toleranceFactor 为保完整性允许超出 maxChars 的倍数
 */
public record ChunkBudget(int maxChars, int overlapChars, int rowsPerChunk, int toleranceFactor) {

    /**
     * 整文档单块的哨兵值：由 wholeDocument() 构造、isWholeDocument() 判定，调用方不需要知道它本身
     */
    private static final int WHOLE_DOCUMENT = Integer.MAX_VALUE;

    private static final int DEFAULT_TOLERANCE_FACTOR = 3;

    private static final int DEFAULT_MAX_CHARS = 1024;

    /**
     * 块重叠默认取块大小的几分之一
     */
    public static final int OVERLAP_DIVISOR = 8;

    /**
     * 容忍倍数上限：乘出来的值仍受 MAX_CHARS_LIMIT 封顶，此处只拦明显填错的量级
     */
    public static final int TOLERANCE_FACTOR_LIMIT = 8;

    /**
     * 块大小上限
     * <p>
     * 真正的硬约束是嵌入模型的输入长度，此处取一个在用模型都容得下的保守值，并在构造期就拦住，
     * 否则超长块要到嵌入那一步才炸
     */
    public static final int MAX_CHARS_LIMIT = 8192;

    /**
     * 表格每块行数上限，同样在构造期校验
     */
    public static final int ROWS_PER_CHUNK_LIMIT = 1000;

    public ChunkBudget {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars 必须 > 0，实际 " + maxChars);
        }
        // 整篇不分块按定义就是"不给预算"，两条上限对它不适用
        if (maxChars != WHOLE_DOCUMENT) {
            if (maxChars > MAX_CHARS_LIMIT) {
                throw new IllegalArgumentException("maxChars 不得超过 " + MAX_CHARS_LIMIT + "，实际 " + maxChars);
            }
            if (rowsPerChunk > ROWS_PER_CHUNK_LIMIT) {
                throw new IllegalArgumentException("rowsPerChunk 不得超过 " + ROWS_PER_CHUNK_LIMIT + "，实际 " + rowsPerChunk);
            }
        }
        if (overlapChars < 0 || overlapChars >= maxChars) {
            throw new IllegalArgumentException("overlapChars 必须落在 [0, maxChars) 区间，实际 " + overlapChars);
        }
        if (rowsPerChunk <= 0) {
            throw new IllegalArgumentException("rowsPerChunk 必须 > 0，实际 " + rowsPerChunk);
        }
        if (toleranceFactor < 1 || toleranceFactor > TOLERANCE_FACTOR_LIMIT) {
            throw new IllegalArgumentException("toleranceFactor 必须落在 [1, " + TOLERANCE_FACTOR_LIMIT
                    + "] 区间，实际 " + toleranceFactor);
        }
    }

    /** 三参构造：容忍倍数取默认值，供尚未开放该配置项的调用方使用 */
    public ChunkBudget(int maxChars, int overlapChars, int rowsPerChunk) {
        this(maxChars, overlapChars, rowsPerChunk, DEFAULT_TOLERANCE_FACTOR);
    }

    /**
     * 给定块大小对应的默认重叠
     * <p>
     * 重叠不只为冗余，它同时是文本切分器回退寻找句末标点的最大距离，取小了切口会落在句子中间——
     * 1024 配 64 对中文长句就常常回退不到句号，故按块大小等比给
     */
    public static int defaultOverlapFor(int maxChars) {
        return Math.max(0, Math.min(maxChars - 1, maxChars / OVERLAP_DIVISOR));
    }

    /**
     * 系统默认预算：全局唯一一份默认值
     * <p>
     * maxChars 取 1024 而非常见的 512：防语义稀释靠章节边界而非把块压小，
     * 而检索 topK 默认 5，块太小会让名额被同一章节的碎片占满，它真正切开的只有超长散文段落
     */
    public static ChunkBudget defaults() {
        return new ChunkBudget(DEFAULT_MAX_CHARS, defaultOverlapFor(DEFAULT_MAX_CHARS), 50);
    }

    /**
     * 整文档不切分：全文作为单块
     */
    public static ChunkBudget wholeDocument() {
        return new ChunkBudget(WHOLE_DOCUMENT, 0, WHOLE_DOCUMENT);
    }

    /**
     * 为保完整性允许撑到的字符数：maxChars 是目标而非硬上限，切开语义单元的代价高于超出目标
     * <p>
     * 各 chunker 据此决定要不要切开一个 Block（表格、代码块），
     * 打包器据此决定整个章节能否不拆成一块；乘出来的值仍受 MAX_CHARS_LIMIT 封顶
     */
    public int toleranceChars() {
        return isWholeDocument() ? WHOLE_DOCUMENT : Math.min(maxChars * toleranceFactor, MAX_CHARS_LIMIT);
    }

    public boolean isWholeDocument() {
        return maxChars == WHOLE_DOCUMENT;
    }
}
```

**设计要点**：
- record 紧凑构造期校验所有取值范围，越界直接抛 `IllegalArgumentException`（不静默兜底）
- `WHOLE_DOCUMENT = Integer.MAX_VALUE` 是内部哨兵，对外用 `wholeDocument()`/`isWholeDocument()`，调用方不接触裸值
- `toleranceChars()` 封顶 `MAX_CHARS_LIMIT`，超长块不会到嵌入才炸

## 文件 3：IngestionSpec.java（record，依赖 ParseProfile + ChunkBudget）

`knowledge/ingestion/IngestionSpec.java`

```java
package org.example.testrag.knowledge.ingestion;

/**
 * 文档级摄取配置：这一篇怎么解析、怎么切，对应 t_knowledge_document.ingestion_spec 一个 JSONB 列
 * <p>
 * 不含 embeddingModel：嵌入模型是知识库级约束性配置，文档级无权覆盖
 *
 * @param version      结构版本，用于未来演进时识别旧值
 * @param parseProfile 解析档位
 * @param budget       分块预算
 */
public record IngestionSpec(int version, ParseProfile parseProfile, ChunkBudget budget) {

    public static final int CURRENT_VERSION = 2;

    public IngestionSpec {
        if (version <= 0) {
            throw new IllegalArgumentException("version 必须 > 0，实际 " + version);
        }
        parseProfile = parseProfile == null ? ParseProfile.defaultProfile() : parseProfile;
        budget = budget == null ? ChunkBudget.defaults() : budget;
    }

    public static IngestionSpec defaults() {
        return new IngestionSpec(CURRENT_VERSION, ParseProfile.defaultProfile(), ChunkBudget.defaults());
    }

    public static IngestionSpec of(ParseProfile parseProfile, ChunkBudget budget) {
        return new IngestionSpec(CURRENT_VERSION, parseProfile, budget);
    }
}
```

**设计要点**：`CURRENT_VERSION = 2`（结构演进用），构造期 null 兜底，`defaults()` 是全系统唯一默认值入口。

## 文件 4：IngestionSpecCodec.java（核心，依赖上面三个 + ObjectMapper + ClientException）

`knowledge/ingestion/IngestionSpecCodec.java`

```java
package org.example.testrag.knowledge.ingestion;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.exception.ClientException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * 文档级摄取配置的读写、校验与归一化：单点
 * <p>
 * 取值范围由 ChunkBudget 与 ParseProfile 的构造期保证，此处只把构造异常翻译成用户可读的报错；
 * 缺失字段一律回落 IngestionSpec.defaults()，全系统只此一份默认值；
 * 前端提交什么形状都在此收敛成规整 JSON 落库，读路径不必再探测
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IngestionSpecCodec {

    /**
     * 预算字段在线路上的键名：本类按它读入，SchemaProvider 按它下发表单，
     * 必须共用这一份常量——两边各写一份字符串的话，键名一改就是提交了却静默走默认值，
     * 前端照常提交、后端照常入库，没有任何一步会报错
     */
    public static final String KEY_MAX_CHARS = "maxChars";
    public static final String KEY_OVERLAP_CHARS = "overlapChars";
    public static final String KEY_ROWS_PER_CHUNK = "rowsPerChunk";
    public static final String KEY_TOLERANCE_FACTOR = "toleranceFactor";

    private static final String KEY_PARSE_PROFILE = "parseProfile";

    /**
     * 不分块哨兵：沿用前端既有约定的 -1，线路上（提交、落库、出参、schema 下发）只有这一个表示
     * <p>
     * 领域对象内部用的是 ChunkBudget 的 Integer.MAX_VALUE，两者的翻译只发生在本类
     */
    public static final int WHOLE_DOCUMENT_SENTINEL = -1;

    private final ObjectMapper objectMapper;

    /**
     * 读：库里的 JSON → 配置对象，空值或损坏一律回落默认
     * <p>
     * 必须走 SpecWire 而不是直接 readValue 成领域对象：库里的 maxChars 是 -1，
     * 撞上 ChunkBudget 的"必须 > 0"校验会被下面的 catch 悄悄换成默认配置，
     * 整篇不分块的文档于是无声地按 1024 切开
     */
    public IngestionSpec read(String json) {
        if (!StringUtils.hasText(json)) {
            return IngestionSpec.defaults();
        }
        try {
            return objectMapper.readValue(json, SpecWire.class).toDomain();
        } catch (Exception e) {
            log.warn("摄取配置解析失败，回落默认配置：{}", json, e);
            return IngestionSpec.defaults();
        }
    }

    /**
     * 写：配置对象 → 落库 JSON
     */
    public String write(IngestionSpec spec) {
        try {
            return objectMapper.writeValueAsString(SpecWire.of(spec == null ? IngestionSpec.defaults() : spec));
        } catch (Exception e) {
            throw new ClientException("摄取配置序列化失败");
        }
    }

    /**
     * 校验并归一化前端提交的配置 JSON，返回落库用的规整 JSON
     *
     * @param rawJson 前端提交的原始 JSON，可空（空表示全默认）
     * @return 规整后的 JSON，入参为空时返回 null（列留空即表示走默认）
     */
    public String normalize(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return null;
        }
        Map<String, Object> raw;
        try {
            raw = objectMapper.readValue(rawJson.trim(), new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new ClientException("摄取配置 JSON 格式不合法");
        }
        try {
            return write(fromMap(raw));
        } catch (IllegalArgumentException e) {
            throw new ClientException("摄取配置不合法：" + e.getMessage());
        }
    }

    private IngestionSpec fromMap(Map<String, Object> raw) {
        return IngestionSpec.of(ParseProfile.from(readString(raw, KEY_PARSE_PROFILE)),
                toBudget(readInt(raw, KEY_MAX_CHARS), readInt(raw, KEY_OVERLAP_CHARS),
                        readInt(raw, KEY_ROWS_PER_CHUNK), readInt(raw, KEY_TOLERANCE_FACTOR)));
    }

    /**
     * 四个整数 → 分块预算：哨兵翻译与缺失回落只有这一份
     * <p>
     * 前端提交的扁平键与库里回读的嵌套 budget 都收在这里；旧数据里的 Integer.MAX_VALUE
     * 同样落回整篇不分块，它正是 ChunkBudget.wholeDocument() 的内部取值
     */
    private static ChunkBudget toBudget(Integer maxChars, Integer overlap, Integer rows, Integer tolerance) {
        if (maxChars != null && maxChars == WHOLE_DOCUMENT_SENTINEL) {
            return ChunkBudget.wholeDocument();
        }
        ChunkBudget defaults = ChunkBudget.defaults();
        int budget = maxChars != null && maxChars > 0 ? maxChars : defaults.maxChars();
        return new ChunkBudget(
                budget,
                // 缺省重叠按块大小等比给：默认预算里那个数是配 1024 的，照搬到小块上会被压到 budget-1，切一片只前进一个字
                overlap != null && overlap >= 0 ? overlap : ChunkBudget.defaultOverlapFor(budget),
                rows != null && rows > 0 ? rows : defaults.rowsPerChunk(),
                tolerance != null && tolerance > 0 ? tolerance : defaults.toleranceFactor());
    }

    private static Integer readInt(Map<String, Object> raw, String key) {
        Object value = raw.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String str && StringUtils.hasText(str)) {
            try {
                return Integer.parseInt(str.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String readString(Map<String, Object> raw, String key) {
        Object value = raw.get(key);
        return value == null ? null : value.toString();
    }

    /**
     * 摄取配置的线路形状：与 IngestionSpec 同构，唯一区别是整篇不分块用
     * WHOLE_DOCUMENT_SENTINEL 表达，而非领域内部的 Integer.MAX_VALUE
     * <p>
     * 线路上进出必须是同一个值：直接序列化领域对象的话，前端提交 -1、库里躺着 2147483647、
     * 出参再原样送回，重新打开编辑弹窗就会在"块大小"里看见一个天文数字
     *
     * @param version      结构版本，缺失按当前版本
     * @param parseProfile 解析档位
     * @param budget       分块预算
     */
    private record SpecWire(int version, ParseProfile parseProfile, BudgetWire budget) {

        static SpecWire of(IngestionSpec spec) {
            ChunkBudget budget = spec.budget();
            return new SpecWire(spec.version(), spec.parseProfile(), budget.isWholeDocument()
                    ? new BudgetWire(WHOLE_DOCUMENT_SENTINEL, 0, WHOLE_DOCUMENT_SENTINEL, budget.toleranceFactor())
                    : new BudgetWire(budget.maxChars(), budget.overlapChars(),
                    budget.rowsPerChunk(), budget.toleranceFactor()));
        }

        IngestionSpec toDomain() {
            return new IngestionSpec(
                    version > 0 ? version : IngestionSpec.CURRENT_VERSION,
                    parseProfile,
                    budget == null
                            ? ChunkBudget.defaults()
                            : toBudget(budget.maxChars(), budget.overlapChars(),
                            budget.rowsPerChunk(), budget.toleranceFactor()));
        }
    }

    /**
     * 分块预算的线路形状：字段允许缺失，缺失一律由 toBudget 回落默认
     */
    private record BudgetWire(Integer maxChars, Integer overlapChars, Integer rowsPerChunk, Integer toleranceFactor) {
    }
}
```

**三个核心方法的设计要点**：
- `read(json)`：库 JSON → `SpecWire` → `toDomain()`。**必须走 SpecWire 中转**，不能直接 readValue 成 IngestionSpec——否则库里 `-1` 撞上 ChunkBudget 的 `>0` 校验会被 catch 静默换默认，整篇不分块的文档无声按 1024 切开
- `write(spec)`：领域对象 → `SpecWire.of()` → JSON。整篇不分块时 `Integer.MAX_VALUE` 翻译回 `-1`，前端编辑弹窗不会看到天文数字
- `normalize(rawJson)`：前端任意形状 JSON → Map → `fromMap` → 构造期校验（越界抛 IllegalArgumentException）→ 翻译成 ClientException → `write` 规整 JSON 落库。空入参返回 null（列留空=走默认）
- `toBudget` 是哨兵翻译的唯一关口：`-1` ↔ `wholeDocument()`，旧数据 `Integer.MAX_VALUE` 也落回整篇不分块



```
四个文件同包自洽，唯一外部依赖是 Jackson（Spring Boot 自带 ObjectMapper Bean，`@RequiredArgsConstructor` 注入）和 testrag 的 `ClientException`。

## 下一步预告
这步完成后，**功能10 update 就能完整不简化复刻**（用 `ingestionSpecCodec.normalize()` + `read()` 处理 ingestionSpec，含状态守卫"运行中禁改"、改名、processMode 切换、ingestionSpec 列用 `CAST(? AS jsonb)` 落库等完整逻辑）。SchemaProvider/schema 端点等你定 A/B 选项后再做。

---

