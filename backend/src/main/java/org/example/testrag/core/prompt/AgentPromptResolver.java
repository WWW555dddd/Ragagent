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
