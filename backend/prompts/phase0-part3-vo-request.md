# Phase 0 · Part 3：VO + Request POJO（接口契约）

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。

---

## 任务目标

在 testrag 项目中创建智能体档案模块的 **全部请求和出参 POJO**。这些是 Controller 和 Service 方法签名的必需依赖，零业务逻辑，纯数据载体。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| Java 版本 | 17 |
| Lombok | 可用（`@Data`、`@Builder`、`@NoArgsConstructor`、`@AllArgsConstructor`） |
| VO 包路径 | `org.example.testrag.controller.vo` |
| Request 包路径 | `org.example.testrag.controller.request` |
| 参考模板 | 现有 `controller/vo/QueryTermMappingVO.java`（纯 @Data） |

---

## 1. Request POJO

### 文件 1：`src/main/java/org/example/testrag/controller/request/AgentProfileSaveRequest.java`

> 创建和更新智能体共用的请求体（更新时 name 可以不传，但传了就是改名）。

```java
package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 智能体新建与改名请求
 */
@Data
public class AgentProfileSaveRequest {

    /**
     * 智能体名称（全局唯一）
     */
    private String name;

    /**
     * 描述（可选，null 或空串表示无描述）
     */
    private String description;

    /**
     * 头像预设标识，由前端从预设表中挑选
     */
    private String avatar;
}
```

### 文件 2：`src/main/java/org/example/testrag/controller/request/AgentPromptSaveRequest.java`

> 保存单个槽位的请求体。content 为空或 null 时表示「清空该槽位，恢复回落内置智能体」。

```java
package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 单个槽位提示词保存请求，内容留空即恢复回落内置智能体
 */
@Data
public class AgentPromptSaveRequest {

    /**
     * 提示词全文。null / 空串 / 纯空白 → 清空（恢复回落内置智能体）
     */
    private String content;
}
```

---

## 2. VO 出参

### 文件 3：`src/main/java/org/example/testrag/controller/vo/AgentProfileVO.java`

> 单个智能体的视图对象，内嵌在 AgentProfileListVO.agents 列表中。

```java
package org.example.testrag.controller.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 智能体视图对象
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AgentProfileVO {

    private String id;

    /**
     * 展示名称
     */
    private String name;

    /**
     * 描述
     */
    private String description;

    /**
     * 头像预设标识
     */
    private String avatar;

    /**
     * 是否内置：内置智能体不可编辑不可删除
     */
    private Boolean builtin;

    /**
     * 是否激活：全局仅允许一个为 true
     */
    private Boolean active;

    /**
     * 自身已填写、且在当前架构下会被读取的槽位数
     */
    private Integer effectiveSlots;

    /**
     * 已填写但当前架构读不到的槽位数
     */
    private Integer inactiveSlots;

    private Date createTime;

    private Date updateTime;
}
```

### 文件 4：`src/main/java/org/example/testrag/controller/vo/AgentProfileListVO.java`

> 智能体列表接口的顶层出参。附加当前执行架构和生效槽位总数，供前端做覆盖率展示。

```java
package org.example.testrag.controller.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 智能体列表，附带当前执行架构供页面标注哪些槽位生效
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AgentProfileListVO {

    /**
     * 当前执行架构，取自 testrag.engine.type，页面只读展示
     */
    private String mode;

    /**
     * 当前架构下生效的槽位总数（全体智能体共用），作覆盖率分母
     */
    private Integer effectiveSlotTotal;

    private List<AgentProfileVO> agents;
}
```

### 文件 5：`src/main/java/org/example/testrag/controller/vo/AgentPromptConfigVO.java`

> 查询某智能体全部槽位配置的出参。内嵌 Slot 内部类携带每个槽位的元数据、生效判定和自身配置内容。

```java
package org.example.testrag.controller.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Set;

/**
 * 某智能体的槽位配置，槽位元数据与生效判定一并下发
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AgentPromptConfigVO {

    private String agentId;

    /**
     * 智能体名称
     */
    private String agentName;

    /**
     * 是否内置
     */
    private Boolean builtin;

    /**
     * 内置智能体的名称，前端文案要指名道姓说清空后沿用谁
     */
    private String defaultAgentName;

    /**
     * 当前执行架构，取自 testrag.engine.type，仅供展示
     */
    private String mode;

    private List<Slot> slots;

    /**
     * 单个槽位配置，含元数据 + 自身内容 + 生效判定
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Slot {

        /**
         * 槽位枚举值（与 AgentPromptSlot.name() 一致）
         */
        private String slotKey;

        /**
         * 展示名称
         */
        private String displayName;

        /**
         * 控制台分栏：WORKFLOW / AGENT / COMMON
         */
        private String group;

        private String groupName;

        /**
         * 该槽位在当前架构下是否生效
         */
        private Boolean effective;

        /**
         * 未生效原因，生效时为 null
         */
        private String inactiveReason;

        /**
         * 必需占位符集合（保存时校验用）
         */
        private Set<String> requiredPlaceholders;

        /**
         * 本智能体自身配置的内容，空串表示未配置并回落内置
         */
        private String content;
    }
}
```

---

## 验收步骤

1. 确保 `controller/vo/` 和 `controller/request/` 目录已存在（应该早就有了）
2. 执行 `mvn compile`，5 个文件全部编译通过（纯 POJO 没有外部依赖）
3. 手动检查：AgentPromptConfigVO 内嵌类 Slot 的 `Set<String> requiredPlaceholders` 字段类型与 AgentPromptSlot 枚举中的定义一致
