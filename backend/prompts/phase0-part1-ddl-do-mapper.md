# Phase 0 · Part 1：DDL + DO + Mapper（数据库层）

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。

---

## 任务目标

在 testrag 项目中为「智能体档案（AgentProfile）」模块搭建数据库层基础设施，创建 **2 张表的 DDL + 2 个 DO 实体 + 2 个 Mapper 接口**。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| 数据库 | **PostgreSQL**（端口 5433） |
| ORM | MyBatis-Plus 3.5.14 |
| ID 生成策略 | `IdType.ASSIGN_ID`（雪花算法，String 类型） |
| 逻辑删除 | 全局配置 `logic-delete-field: deleted`，`logic-delete-value: 1`，`logic-not-delete-value: 0` |
| 自动填充 | `createTime` / `updateTime` / `createBy` / `updateBy` 由 `MybatisPlusMetaObjectHandler` 自动填充（DO 上加 `@TableField(fill = ...)`） |
| SQL 文件放置 | `src/main/resources/db/` 目录下 |
| DAO 包路径 | `org.example.testrag.dao.entity`（DO）+ `org.example.testrag.dao.mapper`（Mapper） |
| 参考模板 | 现有 `QueryTermMappingDO`（`dao/entity/`）和 `QueryTermMappingMapper`（`dao/mapper/`） |

---

## 1. DDL 文件

在 `src/main/resources/db/` 下创建 **2 个 SQL 文件**。

### 文件 1：`src/main/resources/db/t_agent_profile.sql`

```sql
-- 智能体档案表
-- builtin: 1 内置（不可编辑删除） 0 用户创建
-- active:  1 当前激活（全局唯一） 0 未激活
-- deleted: 逻辑删除标记（配合 MyBatis-Plus @TableLogic）
CREATE TABLE IF NOT EXISTS t_agent_profile (
    id          VARCHAR(20)  NOT NULL PRIMARY KEY,
    name        VARCHAR(64)  NOT NULL,
    description VARCHAR(512),
    avatar      VARCHAR(32),
    builtin     SMALLINT     NOT NULL DEFAULT 0,
    active      SMALLINT     NOT NULL DEFAULT 0,
    create_by   VARCHAR(20),
    update_by   VARCHAR(20),
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     SMALLINT     NOT NULL DEFAULT 0
);

-- 内置智能体种子数据：builtin=1, active=1，回落链的基线
-- 后续 AgentPromptResolver 运行时会以此为 fallback
INSERT INTO t_agent_profile
    (id, name, description, avatar, builtin, active, create_by, update_by, create_time, update_time)
VALUES
    ('1935000000000000999', '默认助手', '系统内置智能体，所有空槽位的回落终点', NULL, 1, 1, 'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00')
ON CONFLICT (id) DO NOTHING;
```

### 文件 2：`src/main/resources/db/t_agent_prompt.sql`

```sql
-- 智能体提示词槽位表
-- 一个智能体（t_agent_profile.id）对应多条槽位记录
-- slot_key 取值见 AgentPromptSlot 枚举（Phase 0 Part 2 创建）
-- content 为 NULL 或空串时视为「未配置」，运行时自动回落内置智能体
CREATE TABLE IF NOT EXISTS t_agent_prompt (
    id          VARCHAR(20)  NOT NULL PRIMARY KEY,
    agent_id    VARCHAR(20)  NOT NULL,
    slot_key    VARCHAR(64)  NOT NULL,
    content     TEXT,
    create_by   VARCHAR(20),
    update_by   VARCHAR(20),
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     SMALLINT     NOT NULL DEFAULT 0
);

-- 内置智能体的槽位种子数据（7 个槽位，全部非空）
INSERT INTO t_agent_prompt
    (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time)
VALUES
    ('1935000000000000001', '1935000000000000999', 'SYSTEM_CHAT',       '你是 testrag 智能助手，能处理智能文档检索与问答。',                       'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000002', '1935000000000000999', 'MCP_ANSWER',        '你通过 MCP 工具获取数据后进行综合回答。',                                'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000003', '1935000000000000999', 'MIXED_ANSWER',      '你综合多个数据源的结果进行回答。',                                      'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000004', '1935000000000000999', 'AGENT_MAIN',        '你是一个自主决策的 ReAct Agent，根据用户意图选择合适的工具。',           'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000005', '1935000000000000999', 'KB_ANSWER',         '基于检索到的文档内容回答问题，确保答案准确有据可依。',                   'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000006', '1935000000000000999', 'CONVERSATION_SUMMARY', '请将以下对话压缩为不超过 {summary_max_chars} 字的摘要。',             'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000007', '1935000000000000999', 'RECOMMENDED_QUESTIONS', '基于以下文档片段 {chunks} 和用户问题「{question}」，请生成 {count} 个推荐问题。', 'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00')
ON CONFLICT (id) DO NOTHING;
```

---

## 2. DO 实体类

### 文件 3：`src/main/java/org/example/testrag/dao/entity/AgentProfileDO.java`

```java
package org.example.testrag.dao.entity;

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

/**
 * 智能体档案 DO，对应表 t_agent_profile
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_agent_profile")
public class AgentProfileDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 展示名称，全局唯一
     */
    private String name;

    /**
     * 描述
     */
    private String description;

    /**
     * 头像预设标识，取值由前端预设表定义
     */
    private String avatar;

    /**
     * 是否内置：1 内置（不可编辑删除） 0 用户创建
     */
    private Integer builtin;

    /**
     * 是否激活：1 激活（全局唯一） 0 未激活
     */
    private Integer active;

    /**
     * 创建人（自动填充）
     */
    @TableField(fill = FieldFill.INSERT)
    private String createBy;

    /**
     * 更新人（自动填充）
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updateBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    /**
     * 逻辑删除标记：0 未删除 1 已删除
     */
    @TableLogic
    private Integer deleted;
}
```

### 文件 4：`src/main/java/org/example/testrag/dao/entity/AgentPromptDO.java`

```java
package org.example.testrag.dao.entity;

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

/**
 * 智能体提示词槽位 DO，对应表 t_agent_prompt
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TableName("t_agent_prompt")
public class AgentPromptDO {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /**
     * 所属智能体 id（t_agent_profile.id）
     */
    private String agentId;

    /**
     * 槽位标识，取值见 AgentPromptSlot 枚举
     */
    private String slotKey;

    /**
     * 提示词全文，NULL 或空串视为未配置并回落内置智能体
     */
    private String content;

    /**
     * 创建人（自动填充）
     */
    @TableField(fill = FieldFill.INSERT)
    private String createBy;

    /**
     * 更新人（自动填充）
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updateBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    /**
     * 逻辑删除标记：0 未删除 1 已删除
     */
    @TableLogic
    private Integer deleted;
}
```

---

## 3. Mapper 接口

### 文件 5：`src/main/java/org/example/testrag/dao/mapper/AgentProfileMapper.java`

```java
package org.example.testrag.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.dao.entity.AgentProfileDO;

@Mapper
public interface AgentProfileMapper extends BaseMapper<AgentProfileDO> {
}
```

### 文件 6：`src/main/java/org/example/testrag/dao/mapper/AgentPromptMapper.java`

```java
package org.example.testrag.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.dao.entity.AgentPromptDO;

@Mapper
public interface AgentPromptMapper extends BaseMapper<AgentPromptDO> {
}
```

---

## 验收步骤

1. 把 2 个 SQL 文件导入 PostgreSQL（`psql -h 127.0.0.1 -p 5433 -U postgres -d testrag -f xxx.sql`）
2. 确认 `t_agent_profile` 有 1 条内置智能体种子数据、`t_agent_prompt` 有 7 条种子数据
3. 执行 `mvn compile` 确认 2 个 DO + 2 个 Mapper 编译通过
4. 确认 IDE 没有红线错误
