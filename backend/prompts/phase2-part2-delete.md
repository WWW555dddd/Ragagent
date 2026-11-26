# Phase 2 · Part 2：delete — 删除智能体（DELETE /agents/{id}）

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。
> **前置依赖**：Phase 1 完成（Controller / Service / ServiceImpl 含 create/list/update 及 helper）；Phase 2 Part 1 完成（`mustLoadEditable` 已存在）；Phase 0 完成（`AgentPromptDO` / `AgentPromptMapper` 已存在，表 `t_agent_prompt` 已建）。

---

## 任务目标

新增「删除智能体」端点 `DELETE /agents/{id}`，并**新建** `AgentPromptCacheManager` 空壳类（Phase 4 接 Redis）。本步骤涉及**三道守卫 + 级联 + 事务 + 清缓存**，是 Phase 2 最复杂的数据流。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| 业务异常 | `new ClientException("中文消息")` |
| 逻辑删除 | 全局 `@TableLogic`，`delete(wrapper)` / `deleteById(id)` 实际执行 `UPDATE SET deleted=1`，非物理 DELETE |
| 事务 | `@Transactional(rollbackFor = Exception.class)`（连 checked 异常也回滚） |
| 审计字段 | createBy/updateBy/createTime/updateTime 由 MetaObjectHandler 自动填充，**代码中不手动 set** |

### 已有 helper（直接复用，不要重写）

| 方法 | 来源 | 作用 |
|---|---|---|
| `mustLoadEditable(String id)` | Phase 2 Part 1 | selectById → 不存在抛异常 → isTrue(builtin) 抛"内置智能体不可编辑或删除" → 返回 DO |
| `isTrue(Integer flag)` | Phase 1 | Integer(0/1) → boolean |

### 依赖类（均已存在）

| 类 | 位置 | 关键字段/方法 |
|---|---|---|
| `AgentProfileDO` | `dao/entity/` | id, name, builtin(Integer), active(Integer), deleted |
| `AgentProfileMapper` | `dao/mapper/` | extends BaseMapper\<AgentProfileDO\>，含 deleteById |
| `AgentPromptDO` | `dao/entity/` | id, agentId, slotKey, content, deleted |
| `AgentPromptMapper` | `dao/mapper/` | extends BaseMapper\<AgentPromptDO\>，含 delete(wrapper) |

---

## 设计决策（钉死，严格按此实现，不给 AI 解释空间）

> **决策 ④ 守卫顺序不可逆**：必须按以下顺序执行，禁止调整：
> 1. `mustLoadEditable(id)` — 内置保护（内存判断，1ms）
> 2. `isTrue(profile.getActive())` 拒绝 — 激活中保护（内存判断，1ms）
> 3. `agentPromptMapper.delete(eq(agentId, id))` — 级联清提示词（真动 DB）
> 4. `agentProfileMapper.deleteById(id)` — 删档案（真动 DB）
> 5. `agentPromptCacheManager.clearCache()` — 清缓存
>
> 理由：便宜的校验先做，不可逆的写操作后做（fail fast）。若先级联删再判 builtin/active，失败时已动 DB（虽有事务兜底，但白白占行锁、写 binlog）。

> **决策 ⑥ clearCache 必须在 `@Transactional` 方法体内调用**，禁止挪到 Controller 层或事务外。理由：事务外清缓存若 clearCache 抛异常，会"DB 已变 + 缓存未清 = 脏读且不自愈"；事务内清最坏只是 cache miss（多查一次 DB），不会脏读。

> **决策 ⑦ delete 必须加 `@Transactional(rollbackFor = Exception.class)`**：级联清 prompt + 删 profile 是两条 SQL，必须原子。半成功会留下孤儿 prompt 记录。

---

## 修改点（共 4 处）

### 修改 1：新建 `core/prompt/AgentPromptCacheManager.java`（空壳）

```java
package org.example.testrag.core.prompt;

import org.springframework.stereotype.Component;

/**
 * 智能体提示词缓存管理器
 * <p>
 * Phase 2 先空实现 clearCache()，Phase 4 接 Redis（key: ragent:agent:resolved-prompts）
 * <p>
 * 写操作（delete / activate / savePrompt）完成后必须调用 clearCache()，
 * 让 AgentPromptResolver.resolveAll() 下次重新从 DB 加载，避免问答链路命中脏数据。
 */
@Component
public class AgentPromptCacheManager {

    /**
     * 清空已解析的提示词缓存
     * <p>
     * Phase 4 实现：stringRedisTemplate.delete("ragent:agent:resolved-prompts")
     */
    public void clearCache() {
        // Phase 4 接 Redis 后填充
    }
}
```

### 修改 2：`service/AgentProfileAdminService.java` 追加方法签名

```java
    /**
     * 删除智能体（内置保护 + 激活中保护 + 级联清理提示词）
     *
     * @param id 智能体 id
     */
    void delete(String id);
```

### 修改 3：`service/impl/AgentProfileAdminServiceImpl.java`

**3.1 新增 import：**

```java
import org.example.testrag.core.prompt.AgentPromptCacheManager;
import org.example.testrag.dao.entity.AgentPromptDO;
import org.example.testrag.dao.mapper.AgentPromptMapper;
import org.springframework.transaction.annotation.Transactional;
```

**3.2 新增依赖字段**（追加在 `orchestrationProperties` 字段之后，@RequiredArgsConstructor 自动纳入）：

```java
    private final AgentPromptMapper agentPromptMapper;
    private final AgentPromptCacheManager agentPromptCacheManager;
```

**3.3 追加 delete 方法**（放在 update 方法之后）：

```java
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        // Step 1: 内置保护（mustLoadEditable 复用 Phase 2 Part 1）
        AgentProfileDO profile = mustLoadEditable(id);
        // Step 2: 激活中保护
        if (isTrue(profile.getActive())) {
            throw new ClientException("激活中的智能体不可删除，请先切换至其他智能体");
        }
        // Step 3: 级联清理提示词（逻辑删除：@TableLogic 自动转 UPDATE SET deleted=1）
        agentPromptMapper.delete(
                Wrappers.lambdaQuery(AgentPromptDO.class)
                        .eq(AgentPromptDO::getAgentId, id));
        // Step 4: 删除智能体档案（逻辑删除）
        agentProfileMapper.deleteById(id);
        // Step 5: 清缓存（事务内清，宁可 cache miss 不可脏读）
        agentPromptCacheManager.clearCache();
    }
```

### 修改 4：`controller/AgentProfileController.java` 追加端点

**4.1 新增 import：**

```java
import org.springframework.web.bind.annotation.DeleteMapping;
```

**4.2 追加端点**（放在 update 之后）：

```java
    /**
     * 删除智能体（内置保护 + 激活中保护 + 级联清理提示词）
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") String id) {
        agentProfileAdminService.delete(id);
        return Results.success(null);
    }
```

---

## 技术要点说明（实现者须知）

1. **`agentPromptMapper.delete(wrapper)` 是逻辑删除**：因 `AgentPromptDO` 有 `@TableLogic`，框架自动把 `DELETE` 转成 `UPDATE t_agent_prompt SET deleted=1 WHERE agent_id=? AND deleted=0`。不要手写 UPDATE。
2. **级联顺序：先清子表（prompt）再删父表（profile）**：避免留下指向已删 profile 的孤儿 prompt。
3. **三道守卫顺序不可调**：builtin（最便宜）→ active（次便宜）→ 级联删（最贵且不可逆）。
4. **clearCache 在 @Transactional 方法体内**：事务未提交就清缓存，万一回滚也只是 cache miss，不会脏读。
5. **事务回滚阈值**：`rollbackFor = Exception.class` 连 checked 异常也回滚（Spring 默认只回滚 RuntimeException）。

---

## 验收步骤

1. 执行 `mvn compile`，编译通过
2. 启动应用，带登录态验证（用 list 拿到 id）：

```powershell
# 场景 A：删内置智能体（builtin=true 的「默认助手」）
Invoke-RestMethod -Method Delete -Uri "http://localhost:8080/agents/<内置id>" `
  -Headers @{ "Authorization" = "<登录token>" }
# 预期：message "内置智能体不可编辑或删除"

# 场景 B：删激活中的普通智能体（先 create 一个并 activate 它）
# 预期：message "激活中的智能体不可删除，请先切换至其他智能体"

# 场景 C：删普通未激活智能体
Invoke-RestMethod -Method Delete -Uri "http://localhost:8080/agents/<普通id>" `
  -Headers @{ "Authorization" = "<登录token>" }
# 预期：{"code":"0",...}
```

3. 场景 C 后查库：
   - `SELECT * FROM t_agent_profile WHERE id='<普通id>'` → deleted=1（逻辑删，记录还在）
   - `SELECT * FROM t_agent_prompt WHERE agent_id='<普通id>' AND deleted=0` → 空集（prompt 已逻辑删）
4. 再次调 list，确认已删智能体不再出现（@TableLogic 自动过滤 deleted=1）
