# Phase 1 · Part 3：update — 更新智能体（PUT /agents/{id}）

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。
> **前置依赖**：Phase 1 Part 1、Part 2 已完成（Controller / ServiceImpl 已含 create、list 及 helper 方法）。

---

## 任务目标

在已有文件上**追加**「更新智能体名称与描述」接口：`PUT /agents/{id}`。本步骤是**增量修改**，不要动 create / list 代码。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| 统一返回 | `Results.success()`（无 data 场景） |
| 已有 helper（ServiceImpl 中） | `assertNameAvailable(name, excludeId)`（Part 1 已创建）、`isTrue(Integer)`（Part 2 已创建） |
| 请求体 | `AgentProfileSaveRequest`（name, description, avatar，全部 String 可选，与 create 共用） |

### 本接口业务规则

1. 按 id 查记录，不存在 → 抛 `ClientException("智能体不存在")`
2. **内置智能体保护本阶段暂不实现**（Phase 2 回补），代码中留 TODO 注释标记位置
3. name 可选：传了且非空才改名；改名时走 `assertNameAvailable(newName, id)` 排除自身判重
4. description / avatar **始终显式覆盖**：传 null 就清空原值（前端编辑表单总是提交完整字段）
5. 事务注解本阶段可省（单条 update 原子），Phase 4 涉及缓存联动时再统一加

---

## ⚠️ 核心技术点：为什么必须用显式 lambdaUpdate.set() 而不是 updateById(entity)

MyBatis-Plus 默认字段更新策略是 `FieldStrategy.NOT_NULL`：**updateById(entity) 会自动跳过实体中值为 null 的字段，不拼进 SET 子句**。

| 场景 | updateById(entity) | lambdaUpdate.set(column, null) |
|---|---|---|
| 前端传 `description: null` 想清空描述 | 生成 `SET name=?, avatar=?` — description 被静默忽略，**旧值残留** | 生成 `SET description=null` — **真正清空** |

本项目 description / avatar 是可清空字段，因此必须走 `mapper.update(null, lambdaUpdate)` 显式 set 路线。

---

## 修改点（共 3 处）

### 修改 1：`service/AgentProfileAdminService.java` 追加方法

```java
    /**
     * 更新智能体名称与描述
     *
     * @param id           智能体 id
     * @param requestParam 名称/描述/头像（均可选；description/avatar 传 null 表示清空）
     */
    void update(String id, AgentProfileSaveRequest requestParam);
```

### 修改 2：`service/impl/AgentProfileAdminServiceImpl.java` 追加实现

无需新增 import（Wrappers / StrUtil / ClientException 均已存在）。在 list 方法之后追加：

```java
    @Override
    public void update(String id, AgentProfileSaveRequest requestParam) {
        // Step 1: 存在性校验（内置保护 Phase 2 回补：isTrue(profile.getBuiltin()) 则拒绝编辑）
        AgentProfileDO profile = mustLoad(id);
        // Step 2: 名称可选更新——传了非空 name 才改名，并排除自身判重
        String newName = StrUtil.trimToNull(requestParam.getName());
        if (newName != null) {
            assertNameAvailable(newName, id);
        }
        // Step 3: 显式 set 更新——description/avatar 允许清空为 null，
        // 不能用 updateById(entity)：NOT_NULL 策略会跳过 null 字段导致清不掉
        agentProfileMapper.update(null,
                Wrappers.lambdaUpdate(AgentProfileDO.class)
                        .set(newName != null, AgentProfileDO::getName, newName)
                        .set(AgentProfileDO::getDescription, StrUtil.trimToNull(requestParam.getDescription()))
                        .set(AgentProfileDO::getAvatar, StrUtil.trimToNull(requestParam.getAvatar()))
                        .eq(AgentProfileDO::getId, id));
    }

    /**
     * 按 id 加载，不存在直接拒绝
     */
    private AgentProfileDO mustLoad(String id) {
        AgentProfileDO profile = agentProfileMapper.selectById(id);
        if (profile == null) {
            throw new ClientException("智能体不存在");
        }
        return profile;
    }
```

### 修改 3：`controller/AgentProfileController.java` 追加端点

**3.1 新增 import：**

```java
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
```

**3.2 追加端点**（放在 list 之后）：

```java
    /**
     * 更新智能体名称与描述
     */
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable("id") String id,
                               @RequestBody AgentProfileSaveRequest requestParam) {
        agentProfileAdminService.update(id, requestParam);
        return Results.success();
    }
```

---

## 技术要点说明（实现者须知）

1. **`set(condition, column, value)` 三参重载**：name 是 NOT NULL 列，只在传了非空值时才拼 `SET name=?`；description / avatar 用两参 set 无条件覆盖（null 也会写入）
2. **`assertNameAvailable` 复用**：excludeId=id 时生成的 SQL 是 `WHERE name=? AND id<>?`，改名成自己的名字不会误报重复
3. **mustLoad 返回 DO 而非 void**：Phase 2 加内置保护时直接复用查出的 `profile.getBuiltin()`，不用二次查询
4. **selectById 自带逻辑删除过滤**：已删除（deleted=1）的 id 查出来是 null → 走"智能体不存在"分支，无需手写 deleted 条件

---

## 验收步骤

1. 执行 `mvn compile`，编译通过
2. 启动应用，带登录态依次验证（`<id>` 用 list 接口拿到的非内置智能体 id）：

```powershell
# 场景 A：正常改名 + 改描述
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<id>" `
  -ContentType "application/json" `
  -Headers @{ "Authorization" = "<登录token>" } `
  -Body '{"name":"改名后的智能体","description":"新描述","avatar":"robot"}'

# 场景 B：传 null 清空描述（核心验证点）
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<id>" `
  -ContentType "application/json" `
  -Headers @{ "Authorization" = "<登录token>" } `
  -Body '{"name":"改名后的智能体","description":null,"avatar":null}'
```

3. 场景 A 预期：`{"code":"0",...}`，查库确认 name/description/avatar 均已更新、update_by 为当前登录用户
4. **场景 B 预期（关键）**：查库确认 `description IS NULL` 且 `avatar IS NULL` —— 如果旧值残留，说明实现误用了 updateById，返回本文件「核心技术点」自查
5. 把 name 改成另一个已存在智能体的名称，预期返回 "智能体名称已存在"
6. 用不存在的 id 调用，预期返回 "智能体不存在"
7. 对内置智能体（builtin=true 的「默认助手」）调用，**本阶段预期更新成功**（保护逻辑 Phase 2 才加）
