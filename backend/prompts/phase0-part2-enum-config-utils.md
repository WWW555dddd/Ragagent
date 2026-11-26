# Phase 0 · Part 2：枚举 + 配置 + 工具类（核心基础设施）

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。

---

## 任务目标

在 testrag 项目中创建智能体提示词模块的 **4 个核心基础设施文件**：枚举、配置类、工具类。这些是整个模块的元数据权威源，后续 Service 层全部依赖它们。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| Java 版本 | 17 |
| Spring Boot | 3.5.7 |
| 工具库 | Hutool 5.8.37（`StrUtil`、`CollUtil` 等） |
| Lombok | 可用（`@Getter`、`@ConfigurationProperties` 等） |
| Redis | 已配置，`StringRedisTemplate` 可用 |

---

## 1. 执行架构枚举

### 文件 1：`src/main/java/org/example/testrag/config/OrchestrationMode.java`

```java
package org.example.testrag.config;

import cn.hutool.core.util.StrUtil;

/**
 * 执行架构档位，由 testrag.engine.type 指定
 * <p>
 * 属部署级决策（切换需重启），不开放后台切换
 */
public enum OrchestrationMode {

    /**
     * v1 编排管线：意图分类 → 检索 → 合成，链路确定、延迟低
     */
    WORKFLOW,

    /**
     * v2 ReAct 架构：主 Agent 决策，RAG 管线降级为其中一个 Tool
     */
    AGENT;

    /**
     * 解析配置值，大小写不敏感，无法识别时回落 WORKFLOW
     */
    public static OrchestrationMode of(String value) {
        if (StrUtil.isBlank(value)) {
            return WORKFLOW;
        }
        for (OrchestrationMode mode : values()) {
            if (mode.name().equalsIgnoreCase(value.trim())) {
                return mode;
            }
        }
        return WORKFLOW;
    }
}
```

---

## 2. 执行架构配置

### 文件 2：`src/main/java/org/example/testrag/config/OrchestrationProperties.java`

```java
package org.example.testrag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 执行架构配置
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "testrag.engine")
public class OrchestrationProperties {

    /**
     * 档位取值，可选 workflow（默认）/ agent，大小写不敏感
     */
    private String type = "workflow";

    public OrchestrationMode getMode() {
        return OrchestrationMode.of(type);
    }
}
```

同时需要在 `src/main/resources/application.yml` 中追加一行：

```yaml
testrag:
  engine:
    type: workflow
```

（放在 `sa-token:` 配置块的**上面**，不要嵌套在其他块内）

---

## 3. 提示词槽位枚举（**最关键的元数据权威源**）

### 文件 3：`src/main/java/org/example/testrag/core/prompt/AgentPromptSlot.java`

```java
package org.example.testrag.core.prompt;

import lombok.Getter;
import org.example.testrag.config.OrchestrationMode;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 智能体提示词槽位，是槽位元数据的唯一权威源
 * <p>
 * 槽位按功能命名而非按架构命名：生效范围会随演进变化，不编码进标识符
 */
@Getter
public enum AgentPromptSlot {

    SYSTEM_CHAT("闲聊 / 关于助手", Group.WORKFLOW,
            Set.of(OrchestrationMode.WORKFLOW),
            "Agent 模式下由主 Agent 直接应答",
            Set.of()),

    MCP_ANSWER("MCP 问答", Group.WORKFLOW,
            Set.of(OrchestrationMode.WORKFLOW),
            "Agent 模式下改用原生工具调用，无独立的数据合成环节",
            Set.of()),

    MIXED_ANSWER("混合问答", Group.WORKFLOW,
            Set.of(OrchestrationMode.WORKFLOW),
            "Agent 模式下由主 Agent 综合多个工具的结果",
            Set.of()),

    AGENT_MAIN("Agent 人设", Group.AGENT,
            Set.of(OrchestrationMode.AGENT),
            "WorkFlow 模式不经过 ReAct 架构",
            Set.of()),

    /**
     * 两种架构共用：WorkFlow 下由主链路合成，Agent 下由 RAG Tool 内部合成
     */
    KB_ANSWER("知识库问答", Group.COMMON,
            Set.of(OrchestrationMode.WORKFLOW, OrchestrationMode.AGENT),
            null,
            Set.of()),

    CONVERSATION_SUMMARY("会话压缩", Group.COMMON,
            Set.of(OrchestrationMode.WORKFLOW, OrchestrationMode.AGENT),
            null,
            Set.of("{summary_max_chars}")),

    RECOMMENDED_QUESTIONS("推荐问题", Group.COMMON,
            Set.of(OrchestrationMode.WORKFLOW, OrchestrationMode.AGENT),
            null,
            Set.of("{chunks}", "{count}", "{question}", "{answer}"));

    private final String displayName;

    private final Group group;

    private final Set<OrchestrationMode> effectiveModes;

    /**
     * 未生效时展示给管理员的原因，两种架构都生效的槽位为 null
     */
    private final String inactiveReason;

    /**
     * 必须出现的占位符，缺失会让下游规则静默失效，故在保存时拒绝
     */
    private final Set<String> requiredPlaceholders;

    AgentPromptSlot(String displayName, Group group, Set<OrchestrationMode> effectiveModes,
                    String inactiveReason, Set<String> requiredPlaceholders) {
        this.displayName = displayName;
        this.group = group;
        this.effectiveModes = effectiveModes;
        this.inactiveReason = inactiveReason;
        this.requiredPlaceholders = requiredPlaceholders;
    }

    /**
     * 该槽位在指定架构下是否生效
     */
    public boolean isEffectiveIn(OrchestrationMode mode) {
        return effectiveModes.contains(mode);
    }

    /**
     * 当前架构下真正会被读取的槽位列表，控制台拿它当覆盖率的分母
     */
    public static List<AgentPromptSlot> effectiveIn(OrchestrationMode mode) {
        return Arrays.stream(values())
                .filter(slot -> slot.isEffectiveIn(mode))
                .toList();
    }

    /**
     * 按 name 大小写不敏感查找
     */
    public static Optional<AgentPromptSlot> find(String key) {
        return Arrays.stream(values())
                .filter(slot -> slot.name().equalsIgnoreCase(key))
                .findFirst();
    }

    /**
     * 控制台分栏
     */
    @Getter
    public enum Group {

        WORKFLOW("WorkFlow 专属"),
        AGENT("Agent 专属"),
        COMMON("通用");

        private final String displayName;

        Group(String displayName) {
            this.displayName = displayName;
        }
    }
}
```

---

## 4. 提示词模板工具类

### 文件 4：`src/main/java/org/example/testrag/core/prompt/PromptTemplateUtils.java`

```java
package org.example.testrag.core.prompt;

import cn.hutool.core.util.StrUtil;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 提示词模板工具类：占位符替换 + 格式清理 + section 解析
 */
public final class PromptTemplateUtils {

    private static final Pattern MULTI_BLANK_LINES = Pattern.compile("(\\n){3,}");
    private static final Pattern SECTION_HEADER = Pattern.compile("^---\\s*section:\\s*(\\S+)\\s*---$", Pattern.MULTILINE);

    private PromptTemplateUtils() {
    }

    /**
     * 清理多余空行（连续 3+ 空行压缩为 2 个）并 trim 两端空白
     */
    public static String cleanupPrompt(String prompt) {
        if (prompt == null) {
            return "";
        }
        return MULTI_BLANK_LINES.matcher(prompt).replaceAll("\n\n").trim();
    }

    /**
     * 替换模板中的 {placeholder} 变量
     *
     * @param template 原始模板，内含 {xxx} 占位符
     * @param slots    占位符名 → 值的映射
     * @return 替换后的字符串
     */
    public static String fillSlots(String template, Map<String, String> slots) {
        if (template == null) {
            return "";
        }
        if (slots == null || slots.isEmpty()) {
            return template;
        }
        String result = template;
        for (Map.Entry<String, String> entry : slots.entrySet()) {
            String value = StrUtil.emptyIfNull(entry.getValue());
            result = result.replace("{" + entry.getKey() + "}", value);
        }
        return result;
    }

    /**
     * 将包含 {@code --- section: name ---} 分隔符的模板文件解析为 name → content 映射
     */
    public static Map<String, String> parseSections(String content) {
        Map<String, String> sections = new LinkedHashMap<>();
        if (StrUtil.isBlank(content)) {
            return sections;
        }
        Matcher matcher = SECTION_HEADER.matcher(content);
        int lastStart = -1;
        String lastName = null;
        while (matcher.find()) {
            if (lastName != null) {
                sections.put(lastName, trimSection(content.substring(lastStart, matcher.start())));
            }
            lastName = matcher.group(1);
            lastStart = matcher.end();
        }
        if (lastName != null) {
            sections.put(lastName, trimSection(content.substring(lastStart)));
        }
        return sections;
    }

    private static String trimSection(String section) {
        if (section.startsWith("\n")) {
            section = section.substring(1);
        }
        return section.stripTrailing();
    }
}
```

---

## 验收步骤

1. 确保 `config/` 和 `core/prompt/` 目录已存在（不存在则 `New-Item -ItemType Directory -Force` 创建）
2. 确认 `application.yml` 已追加 `testrag.engine.type: workflow`
3. 执行 `mvn compile`，4 个文件全部编译通过（AgentPromptSlot 依赖 OrchestrationMode，注意创建顺序）
4. 手动验证 `AgentPromptSlot.values().length == 7`
