# Phase 2 · Part 3：activate — 激活智能体（POST /agents/{id}/activate）

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。
> **前置依赖**：Phase 1 完成（`mustLoad` helper 已存在）；Phase 2 Part 2 完成（`AgentPromptCacheManager` 已创建，ServiceImpl 已注入它）。

---

## 任务目标

新增「激活智能体」端点 `POST /agents/{id}/activate`，实现**全局唯一 active 态管理**：先把所有 active=1 清零，再把目标置 1。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| 统一返回 | `Results.success(null)`（无 data 场景） |
| 事务 | `@Transactional(rollbackFor = Exception.class)` |

### 已有 helper（直接复用）

| 方法 | 来源 | 作用 |
|---|---|---|
| `mustLoad(String id)` | Phase 1 | selectById → null 抛"智能体不存在" → 返回 DO |

### 已有依赖（Phase 2 Part 2 注入）

| 字段 | 类型 |
|---|---|
| `agentProfileMapper` | AgentProfileMapper |
| `agentPromptCacheManager` | AgentPromptCacheManager |

---

## 设计决策（钉死，严格按此实现，不给 AI 解释空间）

> **决策 ⑤ 用一条条件 UPDATE 批量清零，禁止 selectList + 循环 updateById**：
> ```java
> agentProfileMapper.update(null,
>     Wrappers.lambdaUpdate(AgentProfileDO.class)
>         .set(AgentProfileDO::getActive, 0)
>         .eq(AgentProfileDO::getActive, 1));
> ```
> 理由：两个管理员同时点"激活"时，条件 UPDATE 在 DB 层靠行锁串行化，无竞态；selectList+循环会让两个事务读到相同中间态互相覆盖，可能产生"全局无激活智能体"的脏态。

> **决策 ⑥ clearCache 必须在 `@Transactional` 方法体内调用**，禁止挪到 Controller 层。理由同 Part 2：事务外清若抛异常会脏读，事务内清最坏 cache miss。

> **决策 ⑦ activate 必须加 `@Transactional(rollbackFor = Exception.class)`**：批量置 0 + 单条置 1 是两条 SQL，必须原子。若 Step 2 失败而 Step 1 已提交，会导致全局无激活智能体（回落链基线丢失），问答链路直接挂。

> **决策 ⑧ activate 用 `mustLoad`，禁止用 `mustLoadEditable`**：内置智能体也可被激活（管理员能在内置/自定义之间任意切换）。若用 mustLoadEditable 会拒绝激活内置智能体，导致用户切到自定义智能体后回不去，回落链基线锁死。
> ⚠️ 守卫的强弱要匹配操作语义——激活是"换现任"，不是"改档案"，别套档案守卫。

---

## 修改点（共 3 处）

### 修改 1：`service/AgentProfileAdminService.java` 追加方法签名

```java
    /**
     * 激活智能体（全局唯一 active 态管理：其他 active 置 0，目标置 1）
     *
     * @param id 智能体 id
     */
    void activate(String id);
```

### 修改 2：`service/impl/AgentProfileAdminServiceImpl.java` 追加方法

无需新增 import（Wrappers / @Transactional / AgentProfileDO / AgentPromptCacheManager 均已在 Part 2 引入）。在 delete 方法之后追加：

```java
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void activate(String id) {
        // Step 1: 存在性校验——用 mustLoad 不用 mustLoadEditable
        //         （内置智能体也可被激活，否则用户切到自定义后回不去）
        mustLoad(id);
        // Step 2: 全局唯一 active 批量置 0（一条条件 UPDATE，禁止 selectList + 循环 updateById）
        //         DB 层行锁自动串行化并发事务，无竞态
        agentProfileMapper.update(null,
                Wrappers.lambdaUpdate(AgentProfileDO.class)
                        .set(AgentProfileDO::getActive, 0)
                        .eq(AgentProfileDO::getActive, 1));
        // Step 3: 目标智能体置 1
        agentProfileMapper.update(null,
                Wrappers.lambdaUpdate(AgentProfileDO.class)
                        .set(AgentProfileDO::getActive, 1)
                        .eq(AgentProfileDO::getId, id));
        // Step 4: 清缓存（事务内清，宁可 cache miss 不可脏读）
        agentPromptCacheManager.clearCache();
    }
```

### 修改 3：`controller/AgentProfileController.java` 追加端点

**3.1 新增 import：**

```java
import org.springframework.web.bind.annotation.PostMapping;
```
（注：PostMapping 在 Phase 1 已用于 create，若已 import 则跳过此步）

**3.2 追加端点**（放在 delete 之后）：

```java
    /**
     * 激活智能体（全局唯一生效态管理）
     */
    @PostMapping("/{id}/activate")
    public Result<Void> activate(@PathVariable("id") String id) {
        agentProfileAdminService.activate(id);
        return Results.success(null);
    }
```

---

## 技术要点说明（实现者须知）

1. **Step 2 用条件 UPDATE 而非循环**：`.set(active, 0).eq(active, 1)` 是"更新值 + WHERE 条件"组合，新手易写成 `.set(active,0).eq(active,0)`（把自己也改一遍）或漏 `.eq` 变全表 UPDATE。正确语义：把所有当前 active=1 的行改成 0。
2. **Step 2/3 顺序不可反**：必须先清零再置 1。若先置 1 再清零，目标刚被置 1 会被 Step 2 的 `.eq(active,1)` 一起清掉。
3. **内置智能体也会被 Step 2 置 0**：这是预期行为——保证全局唯一 active。随后 Step 3 把目标（可能是内置也可能是自定义）置 1。
4. **activate 不检查"已激活则跳过"**：idempotent 设计，重复激活同一智能体只是多跑一次清零+置 1，结果一致。若要加幂等优化可 `if (isTrue(target.getActive())) return;`，但本步骤不要求。
5. **事务原子性**：Step 2/3 在同一事务，Step 3 失败则 Step 2 回滚，绝不会出现"全局无激活智能体"的脏态。

---

## 验收步骤

1. 执行 `mvn compile`，编译通过
2. 启动应用，带登录态验证（先 create 两个普通智能体 A、B）：

```powershell
# 场景 A：激活智能体 A
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/agents/<A_id>/activate" `
  -Headers @{ "Authorization" = "<登录token>" }
# 预期：{"code":"0",...}

# 场景 B：激活智能体 B（切换）
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/agents/<B_id>/activate" `
  -Headers @{ "Authorization" = "<登录token>" }
# 预期：{"code":"0",...}
```

3. 场景 A 后查库：`SELECT id, active FROM t_agent_profile WHERE deleted=0` → 仅 A 的 active=1，其余全 0（含内置智能体也被清零）
4. 场景 B 后查库：仅 B 的 active=1，A 已被清零 → **全局唯一生效态成立**
5. 场景 C：激活内置智能体（用 list 找 builtin=true 的 id）

```powershell
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/agents/<内置id>/activate" `
  -Headers @{ "Authorization" = "<登录token>" }
```

6. **场景 C 预期**：成功（不能报"内置智能体不可..."——activate 用 mustLoad 不卡 builtin）。查库确认内置智能体 active=1，其余清零
7. 场景 D：用不存在的 id 调用，预期"智能体不存在"
8. 调 list 确认返回的 agents 列表中 active 字段正确反映当前激活态（Boolean true/false）
