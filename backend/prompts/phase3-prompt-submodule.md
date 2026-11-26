# Phase 3：Prompt 子模块 — savePrompt / loadPrompts / defaultPrompt

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。
> **前置依赖**：Phase 0/1/2 全部完成。Phase 0 已建 AgentPromptSlot / AgentPromptConfigVO / AgentPromptSaveRequest / AgentPromptDO / AgentPromptMapper；Phase 2 已建 AgentPromptCacheManager（空壳）+ ServiceImpl 已注入 agentPromptMapper / agentPromptCacheManager。

---

## 任务目标

在已有 3 个文件上**追加** 3 个端点，实现智能体提示词槽位管理。本阶段用 `agentPromptMapper` 直接查 DB，**不引入 AgentPromptResolver**（Phase 4 才建，届时再重构内部走 resolver，接口签名不变）。

| 端点 | 方法 | 用途 |
|---|---|---|
| PUT /agents/{id}/prompts/{slotKey} | savePrompt | 保存单个槽位（内容留空恢复回落内置） |
| GET /agents/{id}/prompts | loadPrompts | 查某智能体全部槽位配置（含元数据） |
| GET /agents/prompt-slots/{slotKey}/default | defaultPrompt | 查内置智能体某槽位的原始内容（全局端点，不绑 agentId） |

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| 业务异常 | `new ClientException("中文消息")` |
| 字符串工具 | Hutool `StrUtil` |
| 事务 | `@Transactional(rollbackFor = Exception.class)` |
| 审计字段 | createBy/updateBy/createTime/updateTime 自动填充，不手动 set |
| 逻辑删除 | `@TableLogic`，delete/update 自动加 `WHERE deleted=0` |

### 已有 helper（ServiceImpl 内，直接复用，不要重写）

| 方法 | 作用 |
|---|---|
| `mustLoadEditable(id)` | selectById → 不存在抛"智能体不存在" → isTrue(builtin) 抛"内置智能体不可编辑或删除" → 返回 DO |
| `mustLoad(id)` | 只校验存在性，不卡 builtin |
| `isTrue(Integer)` | Integer(0/1) → boolean |
| `loadBuiltin()` | **本阶段需新增**：查 builtin=1 的智能体，返回 DO 或 null |

### 已有依赖类（直接使用）

| 类 | 位置 | 关键 API |
|---|---|---|
| `AgentPromptSlot` | `core/prompt/` | `find(slotKey)→Optional`、`values()→Slot[]`、`getDisplayName()`、`getGroup().name()/.getDisplayName()`、`isEffectiveIn(mode)`、`getInactiveReason()`、`getRequiredPlaceholders()→Set<String>` |
| `AgentPromptDO` | `dao/entity/` | id, agentId, slotKey, content, deleted |
| `AgentPromptMapper` | `dao/mapper/` | selectList / selectOne / insert / update / exists |
| `AgentPromptConfigVO` | `controller/vo/` | agentId, agentName, builtin, defaultAgentName, mode, slots(List<Slot>)；Slot 内含 slotKey/displayName/group/groupName/effective/inactiveReason/requiredPlaceholders/content |
| `AgentPromptSaveRequest` | `controller/request/` | content(String) |
| `OrchestrationProperties` | `config/` | `getMode()→OrchestrationMode` |
| `AgentPromptCacheManager` | `core/prompt/` | `clearCache()`（Phase 2 空壳） |

---

## 设计决策（钉死，严格按此实现）

> **决策 1：savePrompt 用 `mustLoadEditable`**（与 ragent [L258](file:///e:/IdeaProjects/ragent/bootstrap/src/main/java/com/nageoffer/ai/ragent/rag/service/impl/AgentProfileAdminServiceImpl.java#L258) 一致）。内置智能体的提示词也不能通过 API 改——基线只在部署时通过 SQL 种子定，API 只允许在用户智能体上覆盖。loadPrompts / defaultPrompt 用 mustLoad 或不加载 agent（读操作不卡 builtin）。

> **决策 2：三分支 upsert，顺序钉死**：
> - 先 `exists(agentId, slotKey)` 查在不在
> - 分支 A（在）：`UPDATE SET content = (isBlank(content) ? null : content)`，**哪怕清空也 UPDATE，不 delete**
> - 分支 B（不在 且 content 非空）：`INSERT`
> - 分支 C（不在 且 content 空）：**noop，啥也不做**
> 禁止写成两分支 `if content insert else update`，会漏第三态。

> **决策 3：占位符校验在 persist 之前**。`assertPlaceholdersPresent(slot, content)` 在 exists 检查之前调用，不合规直接抛错，绝不入库。

> **决策 4：清空用 UPDATE SET null，不用 deleteById**。理由：①保留行做"曾配置"证据 ②主键稳定 ③下游 Resolver 主动忽略 null content 即回落，不需要靠行不存在判断。

> **决策 5：savePrompt 加 `@Transactional(rollbackFor = Exception.class)`**。这是对 ragent 的**改进**——ragent [L257-282](file:///e:/IdeaProjects/ragent/bootstrap/src/main/java/com/nageoffer/ai/ragent/rag/service/impl/AgentProfileAdminServiceImpl.java#L257-L282) 没加事务，exists+insert 有竞态窗口。testrag 补上事务兜底。loadPrompts / defaultPrompt 纯读，不加事务。

> **决策 6：loadPrompts 遍历 `AgentPromptSlot.values()`（全部 7 个）**，用 ownMap.get(slot.name()) 查自身内容，缺失填空串。禁止只遍历 ownList，否则未配置槽位前端看不到。

> **决策 7：defaultPrompt 是全局端点，路径 `/agents/prompt-slots/{slotKey}/default`，不绑 agentId**。查的是内置基线，不是某 agent 的覆盖值。Phase 3 直接用 promptMapper 查（Phase 4 再改走 resolver，接口不变）。

> **决策 8：loadPrompts / defaultPrompt 用 promptMapper 直接查，不引入 AgentPromptResolver**。resolver 是 Phase 4 的事，本阶段不建。

---

## 修改点

### 修改 1：`service/AgentProfileAdminService.java` 追加 3 个方法签名

```java
    /**
     * 保存单个提示词槽位（内容留空恢复回落内置智能体）
     */
    void savePrompt(String id, String slotKey, AgentPromptSaveRequest requestParam);

    /**
     * 查询某智能体的全部槽位配置（含元数据 + 生效判定）
     */
    AgentPromptConfigVO loadPrompts(String id);

    /**
     * 查询内置智能体某槽位的默认内容（全局端点，不绑 agentId）
     */
    String defaultPrompt(String slotKey);
```

新增 import：
```java
import org.example.testrag.controller.request.AgentPromptSaveRequest;
import org.example.testrag.controller.vo.AgentPromptConfigVO;
```

### 修改 2：`service/impl/AgentProfileAdminServiceImpl.java`

**2.1 新增 import：**
```java
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.example.testrag.controller.request.AgentPromptSaveRequest;
import org.example.testrag.controller.vo.AgentPromptConfigVO;
```

**2.2 新增 3 个方法 + 2 个 helper**（放在 activate 方法之后、mustLoad 之前）：

```java
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void savePrompt(String id, String slotKey, AgentPromptSaveRequest requestParam) {
        // Step 1: 内置保护（内置智能体的提示词也不可通过 API 改，基线只在部署时定）
        mustLoadEditable(id);
        // Step 2: 槽位合法性校验
        AgentPromptSlot slot = AgentPromptSlot.find(slotKey)
                .orElseThrow(() -> new ClientException("未知的提示词槽位: " + slotKey));
        // Step 3: 内容清洗
        String content = requestParam == null ? null : requestParam.getContent();
        // Step 4: 占位符校验（在 persist 之前，不合规绝不入库）
        assertPlaceholdersPresent(slot, content);
        // Step 5: 三分支 upsert
        boolean existed = agentPromptMapper.exists(Wrappers.lambdaQuery(AgentPromptDO.class)
                .eq(AgentPromptDO::getAgentId, id)
                .eq(AgentPromptDO::getSlotKey, slot.name()));
        if (existed) {
            // 分支 A：已存在 → UPDATE（清空也改，写 null 不删行）
            agentPromptMapper.update(Wrappers.lambdaUpdate(AgentPromptDO.class)
                    .set(AgentPromptDO::getContent, StrUtil.isBlank(content) ? null : content)
                    .eq(AgentPromptDO::getAgentId, id)
                    .eq(AgentPromptDO::getSlotKey, slot.name()));
        } else if (StrUtil.isNotBlank(content)) {
            // 分支 B：不存在 且 内容非空 → INSERT
            AgentPromptDO record = new AgentPromptDO();
            record.setAgentId(id);
            record.setSlotKey(slot.name());
            record.setContent(content);
            agentPromptMapper.insert(record);
        }
        // 分支 C：不存在 且 内容空 → noop
        // Step 6: 清缓存
        agentPromptCacheManager.clearCache();
    }

    @Override
    public AgentPromptConfigVO loadPrompts(String id) {
        // Step 1: 存在性校验（读操作不卡 builtin）
        AgentProfileDO profile = mustLoad(id);
        // Step 2: 当前架构
        OrchestrationMode mode = orchestrationProperties.getMode();
        // Step 3: 加载自身 prompt → Map<slotKey, AgentPromptDO>
        Map<String, AgentPromptDO> own = agentPromptMapper.selectList(
                        Wrappers.lambdaQuery(AgentPromptDO.class)
                                .eq(AgentPromptDO::getAgentId, id))
                .stream()
                .collect(Collectors.toMap(AgentPromptDO::getSlotKey, p -> p, (a, b) -> a));
        // Step 4: 查内置智能体（用于 defaultAgentName 展示）
        AgentProfileDO builtin = loadBuiltin();
        // Step 5: 遍历全部槽位，聚合元数据 + 自身内容
        List<AgentPromptConfigVO.Slot> slots = Arrays.stream(AgentPromptSlot.values())
                .map(slot -> {
                    AgentPromptConfigVO.Slot vo = new AgentPromptConfigVO.Slot();
                    vo.setSlotKey(slot.name());
                    vo.setDisplayName(slot.getDisplayName());
                    vo.setGroup(slot.getGroup().name());
                    vo.setGroupName(slot.getGroup().getDisplayName());
                    vo.setEffective(slot.isEffectiveIn(mode));
                    vo.setInactiveReason(slot.isEffectiveIn(mode) ? null : slot.getInactiveReason());
                    vo.setRequiredPlaceholders(slot.getRequiredPlaceholders());
                    AgentPromptDO ownRecord = own.get(slot.name());
                    vo.setContent(ownRecord == null ? "" : StrUtil.emptyIfNull(ownRecord.getContent()));
                    return vo;
                })
                .collect(Collectors.toList());
        // Step 6: 组装顶层 VO
        AgentPromptConfigVO result = new AgentPromptConfigVO();
        result.setAgentId(id);
        result.setAgentName(profile.getName());
        result.setBuiltin(isTrue(profile.getBuiltin()));
        result.setDefaultAgentName(builtin == null ? null : builtin.getName());
        result.setMode(mode.name().toLowerCase());
        result.setSlots(slots);
        return result;
    }

    @Override
    public String defaultPrompt(String slotKey) {
        // Step 1: 槽位合法性校验
        AgentPromptSlot slot = AgentPromptSlot.find(slotKey)
                .orElseThrow(() -> new ClientException("未知的提示词槽位: " + slotKey));
        // Step 2: 找内置智能体
        AgentProfileDO builtin = loadBuiltin();
        if (builtin == null) {
            return "";
        }
        // Step 3: 直接查内置智能体该槽位的 content（Phase 4 再改走 resolver，接口不变）
        AgentPromptDO prompt = agentPromptMapper.selectOne(
                Wrappers.lambdaQuery(AgentPromptDO.class)
                        .eq(AgentPromptDO::getAgentId, builtin.getId())
                        .eq(AgentPromptDO::getSlotKey, slot.name()));
        return prompt == null ? "" : StrUtil.emptyIfNull(prompt.getContent());
    }

    /**
     * 占位符校验：必填占位符缺失则拒绝保存（在 persist 之前）
     */
    private void assertPlaceholdersPresent(AgentPromptSlot slot, String content) {
        if (StrUtil.isBlank(content) || slot.getRequiredPlaceholders().isEmpty()) {
            return;
        }
        Set<String> missing = slot.getRequiredPlaceholders().stream()
                .filter(placeholder -> !content.contains(placeholder))
                .collect(Collectors.toSet());
        if (!missing.isEmpty()) {
            throw new ClientException(StrUtil.format("「{}」缺少必需占位符：{}",
                    slot.getDisplayName(), String.join("、", missing)));
        }
    }

    /**
     * 查内置智能体，缺失返回 null 由调用方降级
     */
    private AgentProfileDO loadBuiltin() {
        return agentProfileMapper.selectOne(
                Wrappers.lambdaQuery(AgentProfileDO.class)
                        .eq(AgentProfileDO::getBuiltin, 1));
    }
```

### 修改 3：`controller/AgentProfileController.java` 追加 3 个端点

**3.1 新增 import：**
```java
import org.example.testrag.controller.request.AgentPromptSaveRequest;
import org.example.testrag.controller.vo.AgentPromptConfigVO;
```

**3.2 追加端点**（放在 activate 之后）：
```java
    /**
     * 保存单个提示词槽位（内容留空恢复回落内置智能体）
     */
    @PutMapping("/{id}/prompts/{slotKey}")
    public Result<Void> savePrompt(@PathVariable("id") String id,
                                   @PathVariable("slotKey") String slotKey,
                                   @RequestBody AgentPromptSaveRequest requestParam) {
        agentProfileAdminService.savePrompt(id, slotKey, requestParam);
        return Results.success(null);
    }

    /**
     * 查询某智能体的全部槽位配置
     */
    @GetMapping("/{id}/prompts")
    public Result<AgentPromptConfigVO> loadPrompts(@PathVariable("id") String id) {
        return Results.success(agentProfileAdminService.loadPrompts(id));
    }

    /**
     * 查询内置智能体某槽位的默认内容（全局端点）
     */
    @GetMapping("/prompt-slots/{slotKey}/default")
    public Result<String> defaultPrompt(@PathVariable("slotKey") String slotKey) {
        return Results.success(agentProfileAdminService.defaultPrompt(slotKey));
    }
```

---

## 验收步骤

1. `mvn compile` 编译通过
2. 启动应用，带登录态验证：

```powershell
# ① savePrompt：给普通智能体配 SYSTEM_CHAT 槽位
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<普通id>/prompts/SYSTEM_CHAT" `
  -ContentType "application/json" -Headers @{Authorization="<token>"} `
  -Body '{"content":"你是一个测试助手"}'

# ② savePrompt：对内置智能体配槽位 → 应被拒绝
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<内置id>/prompts/SYSTEM_CHAT" `
  -ContentType "application/json" -Headers @{Authorization="<token>"} `
  -Body '{"content":"尝试改基线"}'
# 预期："内置智能体不可编辑或删除"

# ③ savePrompt：缺占位符 → 应被拒绝
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<普通id>/prompts/RECOMMENDED_QUESTIONS" `
  -ContentType "application/json" -Headers @{Authorization="<token>"} `
  -Body '{"content":"没有占位符的内容"}'
# 预期："「推荐问题」缺少必需占位符：{chunks}、{count}、{question}、{answer}"

# ④ savePrompt：传空内容清空 → 查库 content 应为 null（行还在）
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<普通id>/prompts/SYSTEM_CHAT" `
  -ContentType "application/json" -Headers @{Authorization="<token>"} `
  -Body '{"content":""}'
# 查库：SELECT content FROM t_agent_prompt WHERE agent_id=? AND slot_key='SYSTEM_CHAT' → null

# ⑤ loadPrompts：应返回全部 7 个槽位（含未配置的）
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/agents/<普通id>/prompts" `
  -Headers @{Authorization="<token>"}
# 预期：slots 数组长度=7，未配置的 content=""，effective 按 workflow 模式判定

# ⑥ defaultPrompt：查内置基线
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/agents/prompt-slots/SYSTEM_CHAT/default" `
  -Headers @{Authorization="<token>"}
# 预期：返回种子数据里 SYSTEM_CHAT 的 content

# ⑦ defaultPrompt：未知 slotKey
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/agents/prompt-slots/NOT_EXIST/default" `
  -Headers @{Authorization="<token>"}
# 预期："未知的提示词槽位: NOT_EXIST"
```

3. 关键验证点：
   - 场景 ② 内置被拒（决策 1）
   - 场景 ③ 占位符校验在写库前（决策 3）
   - 场景 ④ 清空写 null 不删行（决策 4）—— 查库 `SELECT id, content FROM t_agent_prompt WHERE agent_id=? AND slot_key='SYSTEM_CHAT'` 确认行还在、content 为 null
   - 场景 ⑤ 返回 7 个槽位（决策 6）
