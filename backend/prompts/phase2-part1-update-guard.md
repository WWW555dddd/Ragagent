# Phase 2 · Part 1：update 守卫增强 — 内置智能体保护

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。
> **前置依赖**：Phase 1 已全部完成（AgentProfileController / AgentProfileAdminService / AgentProfileAdminServiceImpl 已含 create / list / update，且 ServiceImpl 内已有 `mustLoad` / `isTrue` 两个 helper）。

---

## 任务目标

在已有 `update` 方法上**增加一道内置智能体保护守卫**：拒绝编辑 builtin=1 的智能体。本步骤是**增量修改**，不动 create / list 代码。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| 业务异常 | `new ClientException("中文消息")` |
| 字符串工具 | Hutool `StrUtil` |

### 已有 helper（ServiceImpl 内，直接复用）

| 方法 | 位置 | 作用 |
|---|---|---|
| `mustLoad(String id)` | 当前 ServiceImpl | selectById → null 抛"智能体不存在" → 返回 DO |
| `isTrue(Integer flag)` | 当前 ServiceImpl | Integer(0/1) → boolean |

### 当前 update 方法 Step 1（Phase 1 写的，含 TODO 注释）

```java
@Override
public void update(String id, AgentProfileSaveRequest requestParam) {
    // Step 1: 存在性校验（内置保护 Phase 2 回补：isTrue(profile.getBuiltin()) 则拒绝编辑）
    AgentProfileDO profile = mustLoad(id);
    // ... 后续 Step 2/3 不变
}
```

### 设计决策（钉死，本步骤相关）

> **决策 ⑦**：update **不加** `@Transactional`（单条 UPDATE 自身原子，标事务会无谓占用 DB 连接）。本步骤保持不变。

> **决策 ②**：守卫分层——update/delete 用 `mustLoadEditable`（含 builtin 保护）；list/activate/prompts 用 `mustLoad`（只校验存在性）。本步骤把 update 从 mustLoad 升级到 mustLoadEditable。

---

## 修改点（共 2 处，均在 `service/impl/AgentProfileAdminServiceImpl.java`）

### 修改 1：新增 `mustLoadEditable` 私有方法

在 `mustLoad` 方法之后追加：

```java
    /**
     * 按 id 加载并校验可编辑性：不存在或内置智能体均拒绝
     * <p>
     * 仅用于 update / delete；activate / list / prompts 用 mustLoad
     */
    private AgentProfileDO mustLoadEditable(String id) {
        AgentProfileDO profile = mustLoad(id);
        if (isTrue(profile.getBuiltin())) {
            throw new ClientException("内置智能体不可编辑或删除");
        }
        return profile;
    }
```

### 修改 2：update 方法 Step 1 改用 mustLoadEditable

把 update 方法第一行：

```java
        // Step 1: 存在性校验（内置保护 Phase 2 回补：isTrue(profile.getBuiltin()) 则拒绝编辑）
        AgentProfileDO profile = mustLoad(id);
```

替换为：

```java
        // Step 1: 存在性 + 内置保护
        AgentProfileDO profile = mustLoadEditable(id);
```

⚠️ 只改这一行，update 的 Step 2（名称可选更新 + 排除自身判重）和 Step 3（显式 lambdaUpdate.set()）**保持不变**。

---

## 技术要点说明（实现者须知）

1. **mustLoadEditable 内部调 mustLoad**：守卫的层级复用，不重复写 selectById 逻辑
2. **builtin 是 Integer(0/1)**：用 `isTrue(profile.getBuiltin())` 转换，不要写 `profile.getBuiltin() == 1`（null 会 NPE）
3. **守卫顺序**：mustLoadEditable 内部先做存在性、再做 builtin 判定——存在性失败时连 builtin 都不查（fail fast）
4. **update 不加事务**：单条 UPDATE 自身原子，标 `@Transactional` 会占连接池资源到方法结束（含 Result 序列化、网络回写），高并发下耗尽连接池

---

## 验收步骤

1. 执行 `mvn compile`，编译通过
2. 启动应用，带登录态验证（用 list 接口拿到智能体 id）：

```powershell
# 场景 A：对内置智能体（builtin=true 的「默认助手」）调用 update
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<内置智能体id>" `
  -ContentType "application/json" `
  -Headers @{ "Authorization" = "<登录token>" } `
  -Body '{"name":"改名尝试"}'
```

3. **场景 A 预期**：返回错误 JSON，message 为"内置智能体不可编辑或删除"（Phase 1 此场景会更新成功，本步骤后必须被拒绝）
4. 场景 B：对普通智能体（builtin=false）调用 update，预期正常更新（与 Phase 1 行为一致）
5. 场景 C：用不存在的 id 调用，预期"智能体不存在"
