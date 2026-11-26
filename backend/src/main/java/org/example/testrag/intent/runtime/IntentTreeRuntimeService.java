package org.example.testrag.intent.runtime;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.intent.core.IntentNode;
import org.example.testrag.intent.core.IntentTreeCacheManager;
import org.example.testrag.intent.dao.entity.IntentNodeDO;
import org.example.testrag.intent.dao.mapper.IntentNodeMapper;
import org.example.testrag.intent.enums.IntentKind;
import org.example.testrag.intent.enums.IntentLevel;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 运行时意图树：Redis 优先，未命中时从 PostgreSQL 构建并回填。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IntentTreeRuntimeService {

    private final IntentNodeMapper intentNodeMapper;
    private final IntentTreeCacheManager cacheManager;
    private final ObjectMapper objectMapper;

    public List<IntentNode> loadEnabledTree() {
        List<IntentNode> cached = cacheManager.getIntentTreeFromCache();
        if (cached != null) {
            return cached;
        }
        List<IntentNodeDO> rows = intentNodeMapper.selectList(
                Wrappers.lambdaQuery(IntentNodeDO.class)
                        .eq(IntentNodeDO::getEnabled, 1)
                        .eq(IntentNodeDO::getDeleted, 0)
                        .orderByAsc(IntentNodeDO::getSortOrder, IntentNodeDO::getId));
        List<IntentNode> roots = buildTree(rows);
        cacheManager.saveIntentTreeToCache(roots);
        log.info("已从 PostgreSQL 构建启用意图树，根节点数={}", roots.size());
        return roots;
    }

    public List<IntentCandidate> loadTopicCandidates() {
        List<IntentCandidate> result = new ArrayList<>();
        collectCandidates(loadEnabledTree(), result);
        return List.copyOf(result);
    }

    private List<IntentNode> buildTree(List<IntentNodeDO> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<String, IntentNode> byCode = new LinkedHashMap<>();
        for (IntentNodeDO row : rows) {
            IntentLevel level = IntentLevel.fromCode(row.getLevel());
            IntentKind kind = IntentKind.fromCode(row.getKind());
            if (level == null || kind == null || StrUtil.isBlank(row.getIntentCode())) {
                log.warn("跳过非法意图节点：id={}, intentCode={}, level={}, kind={}",
                        row.getId(), row.getIntentCode(), row.getLevel(), row.getKind());
                continue;
            }
            IntentNode node = IntentNode.builder()
                    .id(row.getIntentCode())
                    .kbId(row.getKbId())
                    .name(row.getName())
                    .level(level)
                    .parentId(StrUtil.trimToNull(row.getParentCode()))
                    .description(row.getDescription())
                    .examples(parseExamples(row.getExamples()))
                    .kind(kind)
                    .collectionName(row.getCollectionName())
                    .collectionNames(row.getCollectionNames() == null
                            ? List.of() : List.copyOf(row.getCollectionNames()))
                    .mcpToolId(row.getMcpToolId())
                    .topK(row.getTopK())
                    .promptSnippet(row.getPromptSnippet())
                    .promptTemplate(row.getPromptTemplate())
                    .paramPromptTemplate(row.getParamPromptTemplate())
                    .build();
            byCode.put(node.getId(), node);
        }

        List<IntentNode> roots = new ArrayList<>();
        for (IntentNode node : byCode.values()) {
            if (StrUtil.isBlank(node.getParentId())) {
                roots.add(node);
                continue;
            }
            IntentNode parent = byCode.get(node.getParentId());
            if (parent == null) {
                log.warn("跳过父节点未启用的孤儿意图：{} -> {}", node.getId(), node.getParentId());
                continue;
            }
            parent.getChildren().add(node);
        }
        roots.forEach(node -> fillFullPath(node, ""));
        return List.copyOf(roots);
    }

    private void fillFullPath(IntentNode node, String parentPath) {
        String path = parentPath.isBlank() ? node.getName() : parentPath + " → " + node.getName();
        node.setFullPath(path);
        node.getChildren().forEach(child -> fillFullPath(child, path));
    }

    private void collectCandidates(List<IntentNode> nodes, List<IntentCandidate> result) {
        if (nodes == null) {
            return;
        }
        for (IntentNode node : nodes) {
            if (node.getLevel() == IntentLevel.TOPIC
                    && (node.getChildren() == null || node.getChildren().isEmpty())) {
                result.add(new IntentCandidate(node, node.getFullPath()));
            }
            collectCandidates(node.getChildren(), result);
        }
    }

    private List<String> parseExamples(String examples) {
        if (StrUtil.isBlank(examples)) {
            return List.of();
        }
        try {
            List<String> values = objectMapper.readValue(
                    examples, new TypeReference<List<String>>() {});
            return values == null ? List.of() : values.stream()
                    .filter(StrUtil::isNotBlank)
                    .toList();
        } catch (Exception e) {
            log.warn("意图示例 JSON 解析失败: {}", examples);
            return List.of();
        }
    }
}
