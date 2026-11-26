# Phase 1 · Part 2：list — 查询智能体列表（GET /agents）

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。
> **前置依赖**：Phase 1 Part 1 已完成（Controller / Service 接口 / ServiceImpl 三个文件已存在且含 create），Phase 0 Part 2 已完成（AgentPromptSlot 枚举 + OrchestrationProperties 配置类已存在）。

---

## 任务目标

在已有 3 个文件上**追加**「查询智能体列表」接口：`GET /agents`。本步骤是**增量修改**，不要重写 create 相关代码。

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| 统一返回 | `Results.success(data)` |
| 依赖注入 | `@RequiredArgsConstructor` + `private final` 字段（追加新依赖只需加字段） |

### 依赖类说明（均已存在）

| 类 | 位置 | 本步骤用到的 API |
|---|---|---|
| `OrchestrationProperties` | `config/` | `getMode()` → 返回 `OrchestrationMode` 枚举（读取 application.yml 的 `testrag.engine.type`，默认 WORKFLOW） |
| `OrchestrationMode` | `config/` | 枚举 WORKFLOW / AGENT，`name()` 返回枚举名 |
| `AgentPromptSlot` | `core/prompt/` | 静态方法 `effectiveIn(mode)` → 返回当前架构下生效的槽位 List（WORKFLOW 下 6 个：SYSTEM_CHAT/MCP_ANSWER/MIXED_ANSWER/KB_ANSWER/CONVERSATION_SUMMARY/RECOMMENDED_QUESTIONS） |
| `AgentProfileListVO` | `controller/vo/` | mode(String), effectiveSlotTotal(Integer), agents(List\<AgentProfileVO\>) |
| `AgentProfileVO` | `controller/vo/` | id, name, description, avatar, builtin(Boolean), active(Boolean), effectiveSlots(Integer), inactiveSlots(Integer), createTime, updateTime |
| `AgentProfileDO` | `dao/entity/` | builtin/active 是 Integer(0/1)，VO 里是 Boolean，需转换 |

### 本接口业务规则

1. 全量查询（无分页参数），`@TableLogic` 自动过滤 deleted=1
2. 排序：builtin=1 的内置智能体排最前；同组内按 createTime 升序（null 值排最后）
3. **每个智能体的 effectiveSlots / inactiveSlots 本阶段硬编码 0**（真实聚合需要按 agentId 查 prompt 表，Phase 3 引入 AgentPromptMapper 后回补）
4. 顶层的 mode 和 effectiveSlotTotal 用**真实来源**：mode 来自 OrchestrationProperties，effectiveSlotTotal 来自 AgentPromptSlot.effectiveIn(mode).size()

---

## 修改点（共 3 处）

### 修改 1：`service/AgentProfileAdminService.java` 追加方法

在接口中追加（放在 create 方法之后）：

```java
    /**
     * 查询智能体列表
     *
     * @return 列表，附带当前执行架构与生效槽位总数
     */
    AgentProfileListVO list();
```

同时追加 import：

```java
import org.example.testrag.controller.vo.AgentProfileListVO;
```

### 修改 2：`service/impl/AgentProfileAdminServiceImpl.java` 追加实现

**2.1 新增 import：**

```java
import java.util.Comparator;
import java.util.List;
import org.example.testrag.config.OrchestrationMode;
import org.example.testrag.config.OrchestrationProperties;
import org.example.testrag.controller.vo.AgentProfileListVO;
import org.example.testrag.controller.vo.AgentProfileVO;
import org.example.testrag.core.prompt.AgentPromptSlot;
```

**2.2 新增依赖字段**（追加在 `agentProfileMapper` 字段之后，@RequiredArgsConstructor 会自动纳入构造器）：

```java
    private final OrchestrationProperties orchestrationProperties;
```

**2.3 追加实现方法**（放在 create 方法之后）：

```java
    @Override
    public AgentProfileListVO list() {
        // Step 1: 读取当前执行架构
        OrchestrationMode mode = orchestrationProperties.getMode();
        // Step 2: 全量查询 + 排序（内置在前，组内按创建时间升序）
        List<AgentProfileVO> agents = agentProfileMapper.selectList(
                        Wrappers.lambdaQuery(AgentProfileDO.class))
                .stream()
                .sorted(Comparator.comparing((AgentProfileDO each) -> !isTrue(each.getBuiltin()))
                        .thenComparing(AgentProfileDO::getCreateTime,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                .map(this::toVO)
                .toList();
        // Step 3: 组装顶层 VO（生效槽位分母来自槽位枚举元数据）
        AgentProfileListVO result = new AgentProfileListVO();
        result.setMode(mode.name().toLowerCase());
        result.setEffectiveSlotTotal(AgentPromptSlot.effectiveIn(mode).size());
        result.setAgents(agents);
        return result;
    }
```

**2.4 追加两个私有 helper**（放在类尾部）：

```java
    /**
     * DO 转 VO；每个智能体的槽位聚合数 Phase 3 引入 AgentPromptMapper 后回补
     */
    private AgentProfileVO toVO(AgentProfileDO profile) {
        AgentProfileVO vo = new AgentProfileVO();
        vo.setId(profile.getId());
        vo.setName(profile.getName());
        vo.setDescription(profile.getDescription());
        vo.setAvatar(profile.getAvatar());
        vo.setBuiltin(isTrue(profile.getBuiltin()));
        vo.setActive(isTrue(profile.getActive()));
        vo.setEffectiveSlots(0);
        vo.setInactiveSlots(0);
        vo.setCreateTime(profile.getCreateTime());
        vo.setUpdateTime(profile.getUpdateTime());
        return vo;
    }

    /**
     * Integer(0/1) 标志位统一转 Boolean
     */
    private static boolean isTrue(Integer flag) {
        return flag != null && flag == 1;
    }
```

### 修改 3：`controller/AgentProfileController.java` 追加端点

**3.1 新增 import：**

```java
import org.example.testrag.controller.vo.AgentProfileListVO;
import org.springframework.web.bind.annotation.GetMapping;
```

**3.2 追加端点**（放在 create 之后）：

```java
    /**
     * 查询智能体列表
     */
    @GetMapping
    public Result<AgentProfileListVO> list() {
        return Results.success(agentProfileAdminService.list());
    }
```

---

## 技术要点说明（实现者须知）

1. **排序比较器**：`comparing(each -> !isTrue(builtin))` — builtin=1 → false（排前），builtin=0 → true（排后）；第一个参数必须写显式 lambda 类型 `(AgentProfileDO each)`，否则编译器推不出泛型
2. **`Comparator.nullsLast(...)`**：createTime 可能为 null 的历史数据，强制排在最后避免 NPE
3. **Integer→Boolean 转换收敛到 `isTrue()`**：builtin、active 两个标志位复用同一 helper，避免每处写一遍三元表达式
4. **mode 为何用小写**：VO 的 mode 字段是给前端展示/判定的字符串，约定输出 "workflow" / "agent" 小写形式

---

## 验收步骤

1. 执行 `mvn compile`，编译通过
2. 启动应用，带登录态调用：

```powershell
Invoke-RestMethod -Method Get -Uri http://localhost:8080/agents `
  -Headers @{ "Authorization" = "<登录token>" }
```

3. 预期返回结构（内置种子数据在最前）：

```json
{
  "code": "0",
  "data": {
    "mode": "workflow",
    "effectiveSlotTotal": 6,
    "agents": [
      { "name": "默认助手", "builtin": true, "active": true, "effectiveSlots": 0, "...": "..." },
      { "name": "测试智能体", "builtin": false, "active": false, "effectiveSlots": 0, "...": "..." }
    ]
  }
}
```

4. 再创建一个智能体，确认列表按「内置在前 + 创建时间升序」排列
5. 确认 response 中所有 builtin/active 都是 true/false（Boolean），而不是 0/1
