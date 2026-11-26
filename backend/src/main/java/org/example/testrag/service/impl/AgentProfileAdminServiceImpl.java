package org.example.testrag.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.config.OrchestrationMode;
import org.example.testrag.config.OrchestrationProperties;
import org.example.testrag.controller.request.AgentProfileSaveRequest;
import org.example.testrag.controller.request.AgentPromptSaveRequest;
import org.example.testrag.controller.vo.AgentProfileListVO;
import org.example.testrag.controller.vo.AgentProfileVO;
import org.example.testrag.controller.vo.AgentPromptConfigVO;
import org.example.testrag.core.prompt.AgentPromptCacheManager;
import org.example.testrag.core.prompt.AgentPromptResolver;
import org.example.testrag.core.prompt.AgentPromptSlot;
import org.example.testrag.dao.entity.AgentProfileDO;
import org.example.testrag.dao.entity.AgentPromptDO;
import org.example.testrag.dao.mapper.AgentProfileMapper;
import org.example.testrag.dao.mapper.AgentPromptMapper;
import org.example.testrag.service.AgentProfileAdminService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 智能体档案管理 Service 实现
 */
@Service
@RequiredArgsConstructor
public class AgentProfileAdminServiceImpl implements AgentProfileAdminService {

    private final AgentProfileMapper agentProfileMapper;
    private final OrchestrationProperties orchestrationProperties;
    private final AgentPromptMapper agentPromptMapper;
    private final AgentPromptCacheManager agentPromptCacheManager;
    private final AgentPromptResolver agentPromptResolver;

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

    @Override
    public void update(String id, AgentProfileSaveRequest requestParam) {
        // Step 1: 存在性 + 内置保护
        AgentProfileDO profile = mustLoadEditable(id);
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
        // Step 3: 加载自身 prompt → Map<slotKey, content>（走 resolver，非空已过滤）
        Map<String, String> own = agentPromptResolver.loadOwnPrompts(id);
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
                    vo.setContent(own.getOrDefault(slot.name(), ""));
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
        // Step 3: 走 resolver 取内置基线该槽位内容（接口不变，内部重构）
        return agentPromptResolver.loadOwnPrompts(builtin.getId())
                .getOrDefault(slot.name(), "");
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

    /**
     * DO 转 VO；聚合自身非空槽位中当前架构生效/未生效的数量
     * <p>
     * ⚠️ 已知 N+1：list 每个 agent 一次 DB 查询，admin 列表低频可接受
     */
    private AgentProfileVO toVO(AgentProfileDO profile) {
        AgentProfileVO vo = new AgentProfileVO();
        vo.setId(profile.getId());
        vo.setName(profile.getName());
        vo.setDescription(profile.getDescription());
        vo.setAvatar(profile.getAvatar());
        vo.setBuiltin(isTrue(profile.getBuiltin()));
        vo.setActive(isTrue(profile.getActive()));
        // Phase 4 回补：聚合自身非空槽位中当前架构生效/未生效的数量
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
}
