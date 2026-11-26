# Phase 4：AgentPromptResolver — 回落链 + Redis 缓存 + 重构

> **自包含提示词**：本文件内联了所有必要信息，无需查阅项目其他文件即可直接实现。
> **前置依赖**：Phase 0/1/2/3 全部完成。Phase 3 已实现 savePrompt/loadPrompts/defaultPrompt（用 promptMapper 直查）；AgentPromptCacheManager 是空壳（Phase 2 建）；ServiceImpl 已注入 agentPromptMapper / agentPromptCacheManager / orchestrationProperties。

---

## 任务目标

1. **新建** `AgentPromptResolver`：运行时提示词解析器，实现回落链（内置基线 → 激活覆盖）+ Redis 缓存
2. **改造** `AgentPromptCacheManager`：从空壳填上 Redis 实现（getFromCache / saveToCache / clearCache）
3. **重构** `loadPrompts` 和 `defaultPrompt`：改走 `agentPromptResolver.loadOwnPrompts()`，接口签名不变
4. **回补** `list()` 的 effectiveSlots / inactiveSlots 聚合（Phase 1 硬编码 0 的 TODO）

---

## 项目上下文（已内联）

| 项 | 值 |
|---|---|
| 项目根目录 | `E:\IdeaProjects\testrag\backend` |
| 源码根包 | `org.example.testrag` |
| Redis | 已配置，`StringRedisTemplate` 可用 |
| JSON 序列化 | `ObjectMapper` 可用（Spring Boot 自动配置） |
| 字符串工具 | Hutool `StrUtil` |
| 参考模板 | `core/rewrite/QueryTermMappingCacheManager.java`（StringRedisTemplate + ObjectMapper + @Slf4j 的写法） |

### 已有类（直接使用）

| 类 | 位置 | 用途 |
|---|---|---|
| `AgentProfileDO` / `AgentProfileMapper` | `dao/` | 查 builtin=1 / active=1 的智能体 |
| `AgentPromptDO` / `AgentPromptMapper` | `dao/` | 查某 agent 的 prompt 列表 |
| `OrchestrationProperties` | `config/` | `getMode()` |
| `AgentPromptSlot` | `core/prompt/` | 槽位元数据，回补 list 用 `effectiveIn(mode)` |
| `AgentPromptCacheManager` | `core/prompt/` | 本阶段从空壳填上 Redis |

---

## 设计决策（钉死，严格按此实现）

> **决策 1：回落链顺序**——`resolveAll()` 先铺内置智能体的非空槽位（基线），再铺激活智能体的非空槽位（覆盖）。后写者覆盖前者，空白内容不参与覆盖。这样激活智能体空槽位自动回落内置，无需显式复制。

> **决策 2：缓存单 key 存全量**——Redis key `ragent:agent:resolved-prompts` 存整个 resolved Map（JSON 序列化），TTL 1 小时。不按 slot 分 key，因为问答链路一次要拿全部槽位，单 key 一次 GET 比多次 GET 高效。

> **决策 3：缓存读写都 try-catch 降级**——getFromCache 失败返 null 触发直查 DB；saveToCache 失败只记 warn 不抛错。缓存是加速层，绝不能让缓存故障拖垮问答链路。

> **决策 4：loadOwnPrompts 过滤空白**——查某 agent 的 prompt 列表时，`StrUtil.isBlank(content)` 的直接跳过，只返非空内容。这样 putNonBlank 合并时不需要再判空。

> **决策 5：clearCache 仍在事务方法体内调**（Phase 2 决策 ⑥ 延续）。savePrompt / delete / activate 都是 @Transactional 方法，clearCache 在方法体内调，宁可 cache miss 不可脏读。

> **决策 6：回补 list 的 effectiveSlots 用 resolver.loadOwnPrompts**——每个 agent 调一次 loadOwnPrompts 拿自身非空槽位，再 for AgentPromptSlot.values() 统计 effective/inactive。**已知 N+1**：list 每个 agent 一次 DB 查询，admin 列表低频可接受，生产高并发场景再优化为批量查询。

> **决策 7：loadPrompts / defaultPrompt 重构走 resolver，接口签名不变**。Controller 端点路径、入参、出参 VO 结构都不动，只换 ServiceImpl 内部实现。这是"分阶段重构保接口稳定"。

---

## 修改点

### 修改 1：改造 `core/prompt/AgentPromptCacheManager.java`（从空壳填 Redis）

**完整替换文件内容**：

```java
package org.example.testrag.core.prompt;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 智能体提示词缓存管理器
 * <p>
 * 单 key 存全量 resolved Map，TTL 1 小时。缓存是加速层，故障降级直查 DB。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentPromptCacheManager {

    private static final String CACHE_KEY = "ragent:agent:resolved-prompts";
    private static final long TTL_HOURS = 1;

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 读缓存，未命中或反序列化失败返回 null（触发直查 DB）
     */
    public Map<String, String> getFromCache() {
        try {
            String json = stringRedisTemplate.opsForValue().get(CACHE_KEY);
            if (StrUtil.isBlank(json)) {
                return null;
            }
            return objectMapper.readValue(json, new TypeReference<Map<String, String>>() {});
        } catch (Exception e) {
            log.warn("读取智能体提示词缓存失败，降级直查 DB", e);
            return null;
        }
    }

    /**
     * 写缓存，失败只记 warn 不抛错（缓存故障不能拖垮主链路）
     */
    public void saveToCache(Map<String, String> resolved) {
        try {
            String json = objectMapper.writeValueAsString(resolved);
            stringRedisTemplate.opsForValue().set(CACHE_KEY, json, TTL_HOURS, TimeUnit.HOURS);
        } catch (Exception e) {
            log.warn("写入智能体提示词缓存失败", e);
        }
    }

    /**
     * 清缓存（delete / activate / savePrompt 后调用，事务方法体内）
     */
    public void clearCache() {
        stringRedisTemplate.delete(CACHE_KEY);
    }
}
```

### 修改 2：新建 `core/prompt/AgentPromptResolver.java`

```java
package org.example.testrag.core.prompt;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.dao.entity.AgentPromptDO;
import org.example.testrag.dao.entity.AgentProfileDO;
import org.example.testrag.dao.mapper.AgentPromptMapper;
import org.example.testrag.dao.mapper.AgentProfileMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 提示词解析器：运行时被问答链路调用
 * <p>
 * 回落链：先铺内置智能体的非空槽位（基线），再铺激活智能体的非空槽位（覆盖）。
 * 后写者覆盖前者，空白内容不参与覆盖 → 激活智能体空槽位自动回落内置。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentPromptResolver {

    private final AgentProfileMapper agentProfileMapper;
    private final AgentPromptMapper agentPromptMapper;
    private final AgentPromptCacheManager cacheManager;

    /**
     * 解析当前激活智能体的全部生效提示词
     * <p>
     * 先读缓存；未命中则按回落链从 DB 加载：内置基线 → 激活覆盖 → 写缓存
     */
    public Map<String, String> resolveAll() {
        // Step 1: 读缓存
        Map<String, String> cached = cacheManager.getFromCache();
        if (cached != null) {
            return cached;
        }
        // Step 2: 回落链加载
        Map<String, String> resolved = new LinkedHashMap<>();
        // 2a. 内置基线
        AgentProfileDO builtin = loadBuiltin();
        if (builtin != null) {
            putNonBlank(resolved, loadOwnPrompts(builtin.getId()));
        }
        // 2b. 激活覆盖（非空才覆盖，空槽位自动回落内置）
        AgentProfileDO active = loadActive();
        if (active != null && (builtin == null || !active.getId().equals(builtin.getId()))) {
            putNonBlank(resolved, loadOwnPrompts(active.getId()));
        }
        // Step 3: 写缓存
        cacheManager.saveToCache(resolved);
        return resolved;
    }

    /**
     * 加载某智能体自身已配置的非空提示词 → Map<slotKey, content>
     * <p>
     * null/空白的 content 直接跳过（即"未配置，回落内置"）
     */
    public Map<String, String> loadOwnPrompts(String agentId) {
        List<AgentPromptDO> list = agentPromptMapper.selectList(
                Wrappers.lambdaQuery(AgentPromptDO.class)
                        .eq(AgentPromptDO::getAgentId, agentId));
        Map<String, String> result = new LinkedHashMap<>();
        for (AgentPromptDO p : list) {
            if (StrUtil.isNotBlank(p.getContent())) {
                result.put(p.getSlotKey(), p.getContent());
            }
        }
        return result;
    }

    /**
     * 合并 source 到 target：非空才覆盖
     * <p>
     * loadOwnPrompts 已过滤空白，这里直接 put（后写者覆盖前者）
     */
    private void putNonBlank(Map<String, String> target, Map<String, String> source) {
        source.forEach(target::put);
    }

    private AgentProfileDO loadBuiltin() {
        return agentProfileMapper.selectOne(
                Wrappers.lambdaQuery(AgentProfileDO.class)
                        .eq(AgentProfileDO::getBuiltin, 1));
    }

    private AgentProfileDO loadActive() {
        return agentProfileMapper.selectOne(
                Wrappers.lambdaQuery(AgentProfileDO.class)
                        .eq(AgentProfileDO::getActive, 1));
    }
}
```

### 修改 3：`service/impl/AgentProfileAdminServiceImpl.java`

**3.1 新增依赖字段**（agentPromptCacheManager 之后追加）：
```java
    private final AgentPromptResolver agentPromptResolver;
```

**3.2 新增 import：**
```java
import org.example.testrag.core.prompt.AgentPromptResolver;
```

**3.3 重构 `loadPrompts`**——把 Phase 3 直查 promptMapper 的 Step 3 改走 resolver：

把 loadPrompts 里的：
```java
        Map<String, AgentPromptDO> own = agentPromptMapper.selectList(
                        Wrappers.lambdaQuery(AgentPromptDO.class)
                                .eq(AgentPromptDO::getAgentId, id))
                .stream()
                .collect(Collectors.toMap(AgentPromptDO::getSlotKey, p -> p, (a, b) -> a));
```
替换为：
```java
        Map<String, String> own = agentPromptResolver.loadOwnPrompts(id);
```

并把 Slot 构建里的：
```java
                    AgentPromptDO ownRecord = own.get(slot.name());
                    vo.setContent(ownRecord == null ? "" : StrUtil.emptyIfNull(ownRecord.getContent()));
```
替换为：
```java
                    vo.setContent(own.getOrDefault(slot.name(), ""));
```

**3.4 重构 `defaultPrompt`**——把直查 promptMapper 改走 resolver：

把 defaultPrompt 里的：
```java
        AgentPromptDO prompt = agentPromptMapper.selectOne(
                Wrappers.lambdaQuery(AgentPromptDO.class)
                        .eq(AgentPromptDO::getAgentId, builtin.getId())
                        .eq(AgentPromptDO::getSlotKey, slot.name()));
        return prompt == null ? "" : StrUtil.emptyIfNull(prompt.getContent());
```
替换为：
```java
        return agentPromptResolver.loadOwnPrompts(builtin.getId())
                .getOrDefault(slot.name(), "");
```

**3.5 回补 `list()` 的 effectiveSlots / inactiveSlots 聚合**——把 `toVO` 里硬编码 0 的两行：

把 toVO 里：
```java
        vo.setEffectiveSlots(0);
        vo.setInactiveSlots(0);
```
替换为：
```java
        // Phase 4 回补：聚合自身非空槽位中当前架构生效/未生效的数量
        // ⚠️ 已知 N+1：list 每个 agent 一次 DB 查询，admin 列表低频可接受
        Map<String, String> own = agentPromptResolver.loadOwnPrompts(profile.getId());
        int effective = 0, inactive = 0;
        for (AgentPromptSlot slot : AgentPromptSlot.values()) {
            if (own.containsKey(slot.name())) {
                if (slot.isEffectiveIn(orchestrationProperties.getMode())) {
                    effective++;
                } else {
                    inactive++;
                }
            }
        }
        vo.setEffectiveSlots(effective);
        vo.setInactiveSlots(inactive);
```

⚠️ 注意：toVO 现在依赖 `orchestrationProperties` 和 `AgentPromptSlot`，import 已有（Phase 1 引入），无需新增。但 toVO 从无状态变成了有 DB 调用，注释要标明 N+1。

---

## 验收步骤

1. `mvn compile` 编译通过
2. 启动应用，验证回落链：

```powershell
# ① 先确保内置智能体有 SYSTEM_CHAT 基线（种子数据）
# ② 给普通智能体 A 配 SYSTEM_CHAT（覆盖内置）
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<A_id>/prompts/SYSTEM_CHAT" `
  -ContentType "application/json" -Headers @{Authorization="<token>"} `
  -Body '{"content":"我是 A 的专属提示词"}'

# ③ 激活 A
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/agents/<A_id>/activate" `
  -Headers @{Authorization="<token>"}

# ④ 第一次调 resolveAll（缓存空）→ 走 DB 回落链 → 写缓存
#    可在问答链路触发，或临时加个调试端点调 resolver.resolveAll()
#    预期：SYSTEM_CHAT 返回 "我是 A 的专属提示词"（激活覆盖内置）
#          其他 A 未配的槽位返回内置基线内容

# ⑤ 清空 A 的 SYSTEM_CHAT（恢复回落内置）
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/agents/<A_id>/prompts/SYSTEM_CHAT" `
  -ContentType "application/json" -Headers @{Authorization="<token>"} `
  -Body '{"content":""}'

# ⑥ 再调 resolveAll（缓存已被 savePrompt 的 clearCache 清掉，重新走 DB）
#    预期：SYSTEM_CHAT 返回内置基线内容（A 清空后回落）

# ⑦ 验证 list 的 effectiveSlots 已回补
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/agents" -Headers @{Authorization="<token>"}
# 预期：A 的 effectiveSlots 反映真实已配且生效的槽位数（不再是 0）
```

3. 关键验证点：
   - 场景 ④ 激活覆盖内置（决策 1 回落链）
   - 场景 ⑤→⑥ 清空回落内置（决策 1 + Phase 3 决策 4 的 UPDATE SET null 配合）
   - 场景 ⑦ effectiveSlots 真实聚合（决策 6 回补）
   - 缓存验证：第一次 resolveAll 后停 Redis 再调，应降级直查 DB 不报错（决策 3）

4. 缓存故障演练：
   - 停掉 Redis，调 resolveAll，预期走 catch 分支直查 DB，返回正常结果，日志有 warn
   - 恢复 Redis，调 savePrompt 触发 clearCache，预期 Redis DELETE 正常
