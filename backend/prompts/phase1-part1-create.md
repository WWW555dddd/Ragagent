# Phase 1 · Part 1：create — 创建智能体（POST /agents）

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。
> **前置依赖**：Phase 0 已全部完成（表 + DO + Mapper + Request 已存在）。

---

## 任务目标

在 testrag 项目中**新建 3 个文件**（Controller + Service 接口 + Service 实现），实现「创建智能体」接口：`POST /agents`。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| 技术栈 | Java 17 / Spring Boot 3.5.7 / MyBatis-Plus 3.5.14 / Hutool 5.8.37 |
| 统一返回 | `Result<T>`（`common/convention/result/`），工厂方法 `Results.success(data)` |
| 业务异常 | `new ClientException("中文消息")`（`common/convention/exception/`），由 GlobalExceptionHandler 统一转为错误 JSON |
| 依赖注入 | `@RequiredArgsConstructor` + `private final` 字段（构造器注入） |
| 字符串工具 | 统一 Hutool `StrUtil` |
| 审计字段 | createBy/updateBy/createTime/updateTime 由 `MybatisPlusMetaObjectHandler` 自动填充（来自登录态 UserContext），**代码中不要手动 set** |
| ID 生成 | `IdType.ASSIGN_ID` 雪花 id，insert 后自动回填到 DO 的 id 字段 |

### 前置依赖（Phase 0 已创建，直接使用）

| 类 | 位置 | 关键字段 |
|---|---|---|
| `AgentProfileDO` | `dao/entity/` | id, name, description, avatar, builtin(Integer 0/1), active(Integer 0/1), createBy, updateBy, createTime, updateTime, deleted |
| `AgentProfileMapper` | `dao/mapper/` | extends BaseMapper\<AgentProfileDO\>，表 t_agent_profile |
| `AgentProfileSaveRequest` | `controller/request/` | name, description, avatar（全部 String，均可选） |

### 本接口业务规则

1. name 必填：trim 后为空 → 抛 `ClientException("智能体名称不能为空")`
2. name 全局唯一：查库判重（应用层校验，DB 无唯一约束）→ 重复抛 `ClientException("智能体名称已存在")`
3. description / avatar 可选：`StrUtil.trimToNull()` 清洗，空白串统一存 null
4. 用户创建的智能体：`builtin=0`、`active=0`（内置和激活状态由系统管理，本接口写死）
5. 返回新建记录的 id（String）

---

## 需要新建的 3 个文件

### 文件 1：`src/main/java/org/example/testrag/service/AgentProfileAdminService.java`

```java
package org.example.testrag.service;

import org.example.testrag.controller.request.AgentProfileSaveRequest;

/**
 * 智能体档案管理 Service
 */
public interface AgentProfileAdminService {

    /**
     * 创建智能体
     *
     * @param requestParam 名称/描述/头像
     * @return 新建记录 id
     */
    String create(AgentProfileSaveRequest requestParam);
}
```

### 文件 2：`src/main/java/org/example/testrag/service/impl/AgentProfileAdminServiceImpl.java`

```java
package org.example.testrag.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.controller.request.AgentProfileSaveRequest;
import org.example.testrag.dao.entity.AgentProfileDO;
import org.example.testrag.dao.mapper.AgentProfileMapper;
import org.example.testrag.service.AgentProfileAdminService;
import org.springframework.stereotype.Service;

/**
 * 智能体档案管理 Service 实现
 */
@Service
@RequiredArgsConstructor
public class AgentProfileAdminServiceImpl implements AgentProfileAdminService {

    private final AgentProfileMapper agentProfileMapper;

    @Override
    public String create(AgentProfileSaveRequest requestParam) {
        // Step 1: 名称清洗 + 必填校验
        String name = trimmedName(requestParam);
        // Step 2: 名称全局唯一校验
        assertNameAvailable(name, null);
        // Step 3: 构建 DO 并插入（审计字段与 id 由框架自动填充）
        AgentProfileDO profile = new AgentProfileDO();
        profile.setName(name);
        profile.setDescription(StrUtil.trimToNull(requestParam.getDescription()));
        profile.setAvatar(StrUtil.trimToNull(requestParam.getAvatar()));
        profile.setBuiltin(0);
        profile.setActive(0);
        agentProfileMapper.insert(profile);
        // Step 4: 返回雪花 id
        return profile.getId();
    }

    /**
     * 名称清洗：trim 后为空直接拒绝
     */
    private String trimmedName(AgentProfileSaveRequest requestParam) {
        String name = StrUtil.trimToNull(requestParam.getName());
        if (name == null) {
            throw new ClientException("智能体名称不能为空");
        }
        return name;
    }

    /**
     * 名称全局唯一校验
     *
     * @param excludeId 更新场景排除自身，创建场景传 null
     */
    private void assertNameAvailable(String name, String excludeId) {
        boolean duplicated = agentProfileMapper.exists(
                Wrappers.lambdaQuery(AgentProfileDO.class)
                        .eq(AgentProfileDO::getName, name)
                        .ne(StrUtil.isNotBlank(excludeId), AgentProfileDO::getId, excludeId));
        if (duplicated) {
            throw new ClientException("智能体名称已存在");
        }
    }
}
```

### 文件 3：`src/main/java/org/example/testrag/controller/AgentProfileController.java`

```java
package org.example.testrag.controller;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.controller.request.AgentProfileSaveRequest;
import org.example.testrag.service.AgentProfileAdminService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 智能体档案管理
 */
@RestController
@RequestMapping("/agents")
@RequiredArgsConstructor
public class AgentProfileController {

    private final AgentProfileAdminService agentProfileAdminService;

    /**
     * 创建智能体
     */
    @PostMapping
    public Result<String> create(@RequestBody AgentProfileSaveRequest requestParam) {
        return Results.success(agentProfileAdminService.create(requestParam));
    }
}
```

---

## 技术要点说明（实现者须知）

1. **`exists()` 判重**：`BaseMapper.exists(wrapper)` 生成 `SELECT COUNT(*) > 0`，比 selectList 捞全量数据高效
2. **`ne(condition, column, value)` 三参重载**：第一个 boolean 参数控制条件是否拼接，excludeId 为 null 时不会生成 `WHERE id != null` 的废 SQL
3. **不要手动 set 审计字段**：createBy/updateBy/createTime/updateTime 由 MetaObjectHandler 在 insert 时自动填充
4. **`trimToNull` 语义**：`"  "` → null，保证数据库不存纯空白串

---

## 验收步骤

1. 执行 `mvn compile`，3 个文件编译通过
2. 启动应用，带登录态调用（Sa-Token 拦截了所有非 /auth/** 路径）：

```powershell
Invoke-RestMethod -Method Post -Uri http://localhost:8080/agents `
  -ContentType "application/json" `
  -Headers @{ "Authorization" = "<登录token>" } `
  -Body '{"name":"测试智能体","description":"  用于验证 create  ","avatar":null}'
```

3. 预期返回：`{"code":"0","message":null,"data":"19xxxxxxx（雪花id）"}`
4. 用相同 name 再调一次，预期返回错误 JSON：code 为 "A000001"、message 为 "智能体名称已存在"
5. 用空 name（`{"name":"   "}`）调用，预期 message 为 "智能体名称不能为空"
6. 查库确认：description 已 trim、builtin=0、active=0、create_by 为当前登录用户、deleted=0
