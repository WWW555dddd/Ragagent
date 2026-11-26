package org.example.testrag.intent.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.intent.controller.request.IntentNodeCreateRequest;
import org.example.testrag.intent.controller.request.IntentNodeUpdateRequest;
import org.example.testrag.intent.controller.vo.IntentNodeTreeVO;
import org.example.testrag.intent.core.IntentNode;
import org.example.testrag.intent.core.IntentTreeCacheManager;
import org.example.testrag.intent.core.IntentTreeFactory;
import org.example.testrag.intent.dao.entity.IntentNodeDO;
import org.example.testrag.intent.dao.mapper.IntentNodeMapper;
import org.example.testrag.intent.enums.IntentKind;
import org.example.testrag.intent.enums.IntentLevel;
import org.example.testrag.intent.service.IntentTreeService;
import org.example.testrag.knowledge.dao.entity.KnowledgeBaseDO;
import org.example.testrag.knowledge.dao.mapper.KnowledgeBaseMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class IntentTreeServiceImpl extends ServiceImpl<IntentNodeMapper, IntentNodeDO> implements IntentTreeService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final IntentTreeCacheManager intentTreeCacheManager;

    @Override
    public List<IntentNodeTreeVO> getFullTree() {
        List<IntentNodeDO> list = this.list(new LambdaQueryWrapper<IntentNodeDO>()
                .eq(IntentNodeDO::getDeleted, 0)
                .orderByAsc(IntentNodeDO::getSortOrder, IntentNodeDO::getId));

        // 先按 parentCode 分组
        Map<String, List<IntentNodeDO>> parentMap = list.stream()
                .collect(Collectors.groupingBy(node -> {
                    String parent = node.getParentCode();
                    return parent == null ? "ROOT" : parent;
                }));

        // 根节点：parentCode 为空
        List<IntentNodeDO> roots = parentMap.getOrDefault("ROOT", Collections.emptyList());

        // 递归构建树
        List<IntentNodeTreeVO> tree = new ArrayList<>();
        for (IntentNodeDO root : roots) {
            tree.add(buildTree(root, parentMap));
        }
        return tree;
    }

    private IntentNodeTreeVO buildTree(IntentNodeDO current,
                                       Map<String, List<IntentNodeDO>> parentMap) {
        IntentNodeTreeVO result = BeanUtil.toBean(current, IntentNodeTreeVO.class);
        result.setCollectionNames(effectiveCollectionNames(current));
        List<IntentNodeDO> children = parentMap.getOrDefault(current.getIntentCode(), Collections.emptyList());

        if (CollUtil.isNotEmpty(children)) {
            List<IntentNodeTreeVO> childVOs = children.stream()
                    .map(child -> buildTree(child, parentMap))
                    .collect(Collectors.toList());

            result.setChildren(childVOs);
        }

        return result;
    }

    @Override
    public String createNode(IntentNodeCreateRequest requestParam) {
        Assert.notNull(requestParam, () -> new ClientException("请求不能为空"));
        Assert.notBlank(requestParam.getIntentCode(), () -> new ClientException("意图标识不能为空"));
        Assert.notBlank(requestParam.getName(), () -> new ClientException("意图名称不能为空"));
        int level = requestParam.getLevel() == null ? IntentLevel.DOMAIN.getCode() : requestParam.getLevel();
        int kind = requestParam.getKind() == null ? IntentKind.KB.getCode() : requestParam.getKind();
        validateLevel(level);
        validateKind(kind);
        String parentCode = normalizeParentCode(level, requestParam.getParentCode());
        validateHierarchy(level, parentCode, null);

        // 简单重复校验：intentCode 不允许重复
        long count = this.count(new LambdaQueryWrapper<IntentNodeDO>()
                .eq(IntentNodeDO::getIntentCode, requestParam.getIntentCode())
                .eq(IntentNodeDO::getDeleted, 0));
        if (count > 0) {
            throw new ClientException("意图标识已存在: " + requestParam.getIntentCode());
        }

        CollectionBinding collectionBinding = Objects.equals(kind, IntentKind.KB.getCode())
                ? resolveCreateCollectionBinding(requestParam)
                : CollectionBinding.empty();
        if (Objects.equals(requestParam.getLevel(), IntentLevel.TOPIC.getCode())
                && Objects.equals(kind, IntentKind.KB.getCode())
                && collectionBinding.collectionNames().isEmpty()) {
            throw new ClientException("TOPIC级别的RAG检索节点必须至少指定一个目标知识库");
        }

        IntentNodeDO node = IntentNodeDO.builder()
                .intentCode(requestParam.getIntentCode())
                .kbId(collectionBinding.primaryKbId())
                .collectionName(firstOrNull(collectionBinding.collectionNames()))
                .collectionNames(collectionBinding.collectionNames())
                .name(requestParam.getName())
                .level(level)
                .parentCode(parentCode)
                .description(requestParam.getDescription())
                .mcpToolId(requestParam.getMcpToolId())
                .examples(
                        requestParam.getExamples() == null ? null : JSONUtil.toJsonStr(requestParam.getExamples())
                )
                .topK(normalizeTopK(requestParam.getTopK()))
                .kind(kind)
                .sortOrder(
                        requestParam.getSortOrder() == null ? 0 : requestParam.getSortOrder()
                )
                .enabled(
                        requestParam.getEnabled() == null ? 1 : requestParam.getEnabled()
                )
                .createBy(UserContext.getUsername())
                .updateBy(UserContext.getUsername())
                .paramPromptTemplate(requestParam.getParamPromptTemplate())
                .promptSnippet(requestParam.getPromptSnippet())
                .promptTemplate(requestParam.getPromptTemplate())
                .deleted(0)
                .build();

        this.save(node);

        // 清除Redis缓存，下次读取时会重新从数据库加载
        intentTreeCacheManager.clearIntentTreeCache();

        return String.valueOf(node.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateNode(String id, IntentNodeUpdateRequest req) {
        Assert.notNull(req, () -> new ClientException("请求不能为空"));
        IntentNodeDO node = this.getById(id);
        if (node == null || Objects.equals(node.getDeleted(), 1)) {
            throw new ServiceException("节点不存在或已删除: id=" + id);
        }

        if (req.getName() != null) {
            node.setName(req.getName());
        }
        if (req.getLevel() != null) {
            node.setLevel(req.getLevel());
        }
        if (req.getParentCode() != null) {
            node.setParentCode(StrUtil.trimToNull(req.getParentCode()));
        }
        if (req.getDescription() != null) {
            node.setDescription(req.getDescription());
        }
        if (req.getExamples() != null) {
            node.setExamples(JSONUtil.toJsonStr(req.getExamples()));
        }

        CollectionBinding collectionBinding = null;
        if (req.getCollectionNames() != null) {
            collectionBinding = resolveCollectionBinding(req.getCollectionNames());
        } else if (req.getCollectionName() != null) {
            collectionBinding = resolveCollectionBinding(
                    StrUtil.isBlank(req.getCollectionName()) ? List.of() : List.of(req.getCollectionName())
            );
        }
        if (collectionBinding != null) {
            applyCollectionBinding(node, collectionBinding);
        }
        if (req.getTopK() != null) {
            node.setTopK(req.getTopK() <= 0 ? null : normalizeTopK(req.getTopK()));
        }
        if (req.getKind() != null) {
            validateKind(req.getKind());
            node.setKind(req.getKind());
        }
        if (!Objects.equals(node.getKind(), IntentKind.KB.getCode())) {
            applyCollectionBinding(node, CollectionBinding.empty());
        }
        if (Objects.equals(node.getKind(), IntentKind.KB.getCode())
                && Objects.equals(node.getLevel(), IntentLevel.TOPIC.getCode())
                && effectiveCollectionNames(node).isEmpty()) {
            throw new ClientException("TOPIC级别的RAG检索节点必须至少指定一个目标知识库");
        }
        if (req.getSortOrder() != null) {
            node.setSortOrder(req.getSortOrder());
        }
        if (req.getEnabled() != null) {
            node.setEnabled(req.getEnabled());
        }
        if (req.getPromptSnippet() != null) {
            node.setPromptSnippet(req.getPromptSnippet());
        }
        if (req.getPromptTemplate() != null) {
            node.setPromptTemplate(req.getPromptTemplate());
        }
        if (req.getParamPromptTemplate() != null) {
            node.setParamPromptTemplate(req.getParamPromptTemplate());
        }
        if (req.getMcpToolId() != null) {
            node.setMcpToolId(StrUtil.trimToNull(req.getMcpToolId()));
        }
        validateLevel(node.getLevel());
        validateKind(node.getKind());
        node.setParentCode(normalizeParentCode(node.getLevel(), node.getParentCode()));
        validateHierarchy(node.getLevel(), node.getParentCode(), node.getIntentCode());
        validateChildrenLevels(node);
        node.setUpdateBy(UserContext.getUsername());
        this.updateById(node);
        if (req.getEnabled() != null) {
            List<IntentNodeDO> cascadeNodes = Objects.equals(req.getEnabled(), 1)
                    ? includeAncestorsAndDescendants(List.of(node))
                    : includeDescendants(List.of(node));
            String operator = UserContext.getUsername();
            cascadeNodes.forEach(item -> {
                item.setEnabled(req.getEnabled());
                item.setUpdateBy(operator);
            });
            this.updateBatchById(cascadeNodes);
        }

        // 清除Redis缓存，下次读取时会重新从数据库加载
        intentTreeCacheManager.clearIntentTreeCache();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteNode(String id) {
        IntentNodeDO node = this.getById(id);
        if (node == null || Objects.equals(node.getDeleted(), 1)) {
            throw new ServiceException("节点不存在或已删除: id=" + id);
        }
        List<IntentNodeDO> cascadeNodes = includeDescendants(List.of(node));
        this.removeByIds(cascadeNodes.stream().map(IntentNodeDO::getId).toList());

        // 清除Redis缓存，下次读取时会重新从数据库加载
        intentTreeCacheManager.clearIntentTreeCache();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchEnableNodes(List<String> ids) {
        List<IntentNodeDO> targetNodes = listAndValidateTargetNodes(ids);
        List<IntentNodeDO> cascadeNodes = includeAncestorsAndDescendants(targetNodes);
        String operator = UserContext.getUsername();
        cascadeNodes.forEach(node -> {
            node.setEnabled(1);
            node.setUpdateBy(operator);
        });
        this.updateBatchById(cascadeNodes);
        intentTreeCacheManager.clearIntentTreeCache();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchDisableNodes(List<String> ids) {
        List<IntentNodeDO> targetNodes = listAndValidateTargetNodes(ids);
        List<IntentNodeDO> cascadeNodes = includeDescendants(targetNodes);
        String operator = UserContext.getUsername();
        cascadeNodes.forEach(node -> {
            node.setEnabled(0);
            node.setUpdateBy(operator);
        });
        this.updateBatchById(cascadeNodes);
        intentTreeCacheManager.clearIntentTreeCache();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchDeleteNodes(List<String> ids) {
        List<IntentNodeDO> targetNodes = listAndValidateTargetNodes(ids);
        List<IntentNodeDO> cascadeNodes = includeDescendants(targetNodes);
        this.removeByIds(cascadeNodes.stream().map(IntentNodeDO::getId).toList());
        intentTreeCacheManager.clearIntentTreeCache();
    }

    @Override
    public int initFromFactory() {
        List<IntentNode> roots = IntentTreeFactory.buildIntentTree();
        List<IntentNode> allNodes = flatten(roots);

        int sort = 0;
        int created = 0;

        for (IntentNode node : allNodes) {
            // 如果已经存在相同 intentCode，就跳过，避免重复初始化
            if (existsByIntentCode(node.getId())) {
                continue;
            }

            IntentNodeCreateRequest nodeCreateRequest = IntentNodeCreateRequest.builder()
                    .kbId(node.getKbId())
                    .intentCode(node.getId())
                    .name(node.getName())
                    .level(mapLevel(node.getLevel()))
                    .parentCode(node.getParentId())
                    .description(node.getDescription())
                    .examples(node.getExamples())
                    .topK(normalizeTopK(node.getTopK()))
                    .kind(mapKind(node.getKind()))
                    .mcpToolId(node.getMcpToolId())
                    .sortOrder(sort++)
                    .enabled(1)
                    .promptTemplate(node.getPromptTemplate())
                    .promptSnippet(node.getPromptSnippet())
                    .paramPromptTemplate(node.getParamPromptTemplate())
                    .build();
            createNode(nodeCreateRequest);
            created++;
        }

        return created;
    }

    /**
     * 展平树结构：保证父节点在前，子节点在后（先根遍历）
     */
    private List<IntentNode> flatten(List<IntentNode> roots) {
        List<IntentNode> result = new ArrayList<>();
        Deque<IntentNode> stack = new ArrayDeque<>(roots);
        while (!stack.isEmpty()) {
            IntentNode n = stack.pop();
            result.add(n);
            if (n.getChildren() != null && !n.getChildren().isEmpty()) {
                // 为了保证父在前 / 子在后，这里逆序压栈
                List<IntentNode> children = n.getChildren();
                for (int i = children.size() - 1; i >= 0; i--) {
                    stack.push(children.get(i));
                }
            }
        }
        return result;
    }

    /**
     * IntentNode.Level -> Integer（0/1/2）
     */
    private int mapLevel(IntentLevel level) {
        return level.getCode();
    }

    /**
     * IntentKind -> Integer（0=KB, 1=SYSTEM, 2=MCP）
     */
    private int mapKind(IntentKind kind) {
        if (kind == null) {
            return 0; // 默认 KB
        }
        return kind.getCode();
    }

    /**
     * 判断 intentCode 是否已存在，避免重复插入
     */
    private boolean existsByIntentCode(String intentCode) {
        return baseMapper.selectCount(
                new LambdaQueryWrapper<IntentNodeDO>()
                        .eq(IntentNodeDO::getIntentCode, intentCode)
                        .eq(IntentNodeDO::getDeleted, 0)
        ) > 0;
    }

    /**
     * 规范化节点级 TopK：
     * - null 表示未配置，回退全局默认
     * - 仅允许正整数
     */
    private Integer normalizeTopK(Integer topK) {
        if (topK == null) {
            return null;
        }
        if (topK <= 0) {
            throw new ClientException("节点级 TopK 必须大于 0");
        }
        return topK;
    }

    /**
     * 创建接口兼容旧的 kbId，同时将新的 collectionNames 作为明确的优先输入
     */
    private CollectionBinding resolveCreateCollectionBinding(IntentNodeCreateRequest request) {
        if (request.getCollectionNames() != null) {
            return resolveCollectionBinding(request.getCollectionNames());
        }
        if (StrUtil.isBlank(request.getKbId())) {
            return CollectionBinding.empty();
        }
        KnowledgeBaseDO knowledgeBase = knowledgeBaseMapper.selectById(request.getKbId());
        if (knowledgeBase == null || Objects.equals(knowledgeBase.getDeleted(), 1)) {
            throw new ClientException("知识库不存在或已删除: " + request.getKbId());
        }
        return new CollectionBinding(List.of(knowledgeBase.getCollectionName()), knowledgeBase.getId());
    }

    /**
     * 校验 Collection 均来自有效知识库，并保持前端选择顺序
     */
    private CollectionBinding resolveCollectionBinding(List<String> requestedCollectionNames) {
        List<String> collectionNames = normalizeCollectionNames(requestedCollectionNames);
        if (collectionNames.isEmpty()) {
            return CollectionBinding.empty();
        }

        List<KnowledgeBaseDO> knowledgeBases = knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseDO>()
                        .in(KnowledgeBaseDO::getCollectionName, collectionNames)
                        .eq(KnowledgeBaseDO::getDeleted, 0)
        );
        Map<String, KnowledgeBaseDO> byCollectionName = knowledgeBases.stream()
                .collect(Collectors.toMap(KnowledgeBaseDO::getCollectionName, item -> item));
        List<String> missing = collectionNames.stream()
                .filter(collectionName -> !byCollectionName.containsKey(collectionName))
                .toList();
        if (!missing.isEmpty()) {
            throw new ClientException("知识库 Collection 不存在或已删除: " + missing);
        }

        return new CollectionBinding(
                collectionNames,
                byCollectionName.get(collectionNames.get(0)).getId()
        );
    }

    private List<String> normalizeCollectionNames(List<String> collectionNames) {
        if (collectionNames == null) {
            return List.of();
        }
        LinkedHashSet<String> normalized = collectionNames.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(StrUtil::isNotBlank)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return List.copyOf(normalized);
    }

    private void applyCollectionBinding(IntentNodeDO node, CollectionBinding binding) {
        node.setCollectionNames(binding.collectionNames());
        node.setCollectionName(firstOrNull(binding.collectionNames()));
        node.setKbId(binding.primaryKbId());
    }

    private List<String> effectiveCollectionNames(IntentNodeDO node) {
        if (CollUtil.isNotEmpty(node.getCollectionNames())) {
            return normalizeCollectionNames(node.getCollectionNames());
        }
        if (StrUtil.isNotBlank(node.getCollectionName())) {
            return List.of(node.getCollectionName().trim());
        }
        return List.of();
    }

    private String firstOrNull(List<String> values) {
        return CollUtil.isEmpty(values) ? null : values.get(0);
    }

    private record CollectionBinding(List<String> collectionNames, String primaryKbId) {

        private static CollectionBinding empty() {
            return new CollectionBinding(List.of(), null);
        }
    }

    private void validateLevel(Integer level) {
        if (level == null || level < IntentLevel.DOMAIN.getCode() || level > IntentLevel.TOPIC.getCode()) {
            throw new ClientException("意图层级只能为 0(DOMAIN)、1(CATEGORY)、2(TOPIC)");
        }
    }

    private void validateKind(Integer kind) {
        if (IntentKind.fromCode(kind) == null) {
            throw new ClientException("意图类型只能为 0(KB)、1(SYSTEM)、2(MCP)");
        }
    }

    private String normalizeParentCode(Integer level, String parentCode) {
        if (Objects.equals(level, IntentLevel.DOMAIN.getCode())) {
            if (StrUtil.isNotBlank(parentCode)) {
                throw new ClientException("DOMAIN 根节点不能指定父节点");
            }
            return null;
        }
        String normalized = StrUtil.trimToNull(parentCode);
        if (normalized == null) {
            throw new ClientException("CATEGORY/TOPIC 节点必须指定父节点");
        }
        return normalized;
    }

    /**
     * 保证严格的三级结构，并禁止把节点移动到自身或后代节点下形成环。
     */
    private void validateHierarchy(Integer level, String parentCode, String selfCode) {
        validateLevel(level);
        if (Objects.equals(level, IntentLevel.DOMAIN.getCode())) {
            if (StrUtil.isNotBlank(parentCode)) {
                throw new ClientException("DOMAIN 根节点不能指定父节点");
            }
            return;
        }
        if (StrUtil.isBlank(parentCode)) {
            throw new ClientException("CATEGORY/TOPIC 节点必须指定父节点");
        }
        if (Objects.equals(parentCode, selfCode)) {
            throw new ClientException("节点不能以自身作为父节点");
        }

        IntentNodeDO parent = this.getOne(new LambdaQueryWrapper<IntentNodeDO>()
                .eq(IntentNodeDO::getIntentCode, parentCode)
                .eq(IntentNodeDO::getDeleted, 0), false);
        if (parent == null) {
            throw new ClientException("父节点不存在: " + parentCode);
        }
        if (!Objects.equals(parent.getLevel(), level - 1)) {
            throw new ClientException(String.format(
                    "层级关系不合法：%s 节点只能挂在 %s 节点下",
                    IntentLevel.fromCode(level),
                    IntentLevel.fromCode(level - 1)));
        }
        if (StrUtil.isNotBlank(selfCode)) {
            List<IntentNodeDO> descendants = collectDescendants(
                    selfCode, buildChildrenMap(listActiveNodes()));
            boolean movesUnderDescendant = descendants.stream()
                    .anyMatch(item -> Objects.equals(item.getIntentCode(), parentCode));
            if (movesUnderDescendant) {
                throw new ClientException("节点不能移动到自己的子节点下");
            }
        }
    }

    private void validateChildrenLevels(IntentNodeDO node) {
        List<IntentNodeDO> children = this.list(new LambdaQueryWrapper<IntentNodeDO>()
                .eq(IntentNodeDO::getParentCode, node.getIntentCode())
                .eq(IntentNodeDO::getDeleted, 0));
        boolean invalid = children.stream()
                .anyMatch(child -> !Objects.equals(child.getLevel(), node.getLevel() + 1));
        if (invalid) {
            throw new ClientException("调整节点层级会破坏现有子节点层级，请先调整其子节点");
        }
    }

    private List<IntentNodeDO> includeDescendants(List<IntentNodeDO> targets) {
        Map<String, List<IntentNodeDO>> childrenMap = buildChildrenMap(listActiveNodes());
        Map<String, IntentNodeDO> cascaded = new LinkedHashMap<>();
        for (IntentNodeDO target : targets) {
            cascaded.put(target.getId(), target);
            for (IntentNodeDO descendant : collectDescendants(target.getIntentCode(), childrenMap)) {
                cascaded.put(descendant.getId(), descendant);
            }
        }
        return List.copyOf(cascaded.values());
    }

    /**
     * 启用节点时同时启用完整后代子树和父级路径，避免出现“叶子启用但父节点停用”的断裂状态。
     */
    private List<IntentNodeDO> includeAncestorsAndDescendants(List<IntentNodeDO> targets) {
        Map<String, IntentNodeDO> cascaded = new LinkedHashMap<>();
        for (IntentNodeDO node : includeDescendants(targets)) {
            cascaded.put(node.getId(), node);
        }
        Map<String, IntentNodeDO> byCode = listActiveNodes().stream()
                .collect(Collectors.toMap(IntentNodeDO::getIntentCode, item -> item));
        Set<String> visited = new LinkedHashSet<>();
        for (IntentNodeDO target : targets) {
            String parentCode = target.getParentCode();
            while (StrUtil.isNotBlank(parentCode) && visited.add(parentCode)) {
                IntentNodeDO parent = byCode.get(parentCode);
                if (parent == null) {
                    break;
                }
                cascaded.put(parent.getId(), parent);
                parentCode = parent.getParentCode();
            }
        }
        return List.copyOf(cascaded.values());
    }

    private List<IntentNodeDO> listAndValidateTargetNodes(List<String> ids) {
        Assert.notEmpty(ids, () -> new ClientException("请至少选择一个节点"));
        List<String> normalizedIds = ids.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        Assert.notEmpty(normalizedIds, () -> new ClientException("节点ID不能为空"));
        List<IntentNodeDO> targetNodes = this.list(new LambdaQueryWrapper<IntentNodeDO>()
                .in(IntentNodeDO::getId, normalizedIds)
                .eq(IntentNodeDO::getDeleted, 0));
        if (targetNodes.size() != normalizedIds.size()) {
            Set<String> existingIds = targetNodes.stream().map(IntentNodeDO::getId).collect(Collectors.toSet());
            List<String> missingIds = normalizedIds.stream()
                    .filter(id -> !existingIds.contains(id))
                    .limit(5)
                    .toList();
            throw new ClientException("节点不存在或已删除: " + missingIds);
        }
        return targetNodes;
    }

    private List<IntentNodeDO> listActiveNodes() {
        return this.list(new LambdaQueryWrapper<IntentNodeDO>()
                .eq(IntentNodeDO::getDeleted, 0));
    }

    private Map<String, List<IntentNodeDO>> buildChildrenMap(List<IntentNodeDO> nodes) {
        return nodes.stream().collect(Collectors.groupingBy(node -> {
            String parentCode = node.getParentCode();
            return parentCode == null ? "ROOT" : parentCode;
        }));
    }

    private List<IntentNodeDO> collectDescendants(String intentCode, Map<String, List<IntentNodeDO>> childrenMap) {
        if (StrUtil.isBlank(intentCode)) {
            return Collections.emptyList();
        }
        List<IntentNodeDO> result = new ArrayList<>();
        Deque<IntentNodeDO> stack = new ArrayDeque<>(
                childrenMap.getOrDefault(intentCode, Collections.emptyList())
        );
        while (!stack.isEmpty()) {
            IntentNodeDO current = stack.pop();
            result.add(current);
            List<IntentNodeDO> children = childrenMap.getOrDefault(current.getIntentCode(), Collections.emptyList());
            for (int i = children.size() - 1; i >= 0; i--) {
                stack.push(children.get(i));
            }
        }
        return result;
    }

    private String summarizeNodeNames(List<IntentNodeDO> nodes) {
        return nodes.stream()
                .limit(3)
                .map(item -> StrUtil.blankToDefault(item.getName(), item.getIntentCode()))
                .collect(Collectors.joining("、"));
    }
}
