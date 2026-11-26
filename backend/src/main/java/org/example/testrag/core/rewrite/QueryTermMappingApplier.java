package org.example.testrag.core.rewrite;

import lombok.extern.slf4j.Slf4j;
import org.example.testrag.dao.entity.QueryTermMappingDO;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 按优先级应用关键词映射规则。
 */
@Slf4j
@Component
public class QueryTermMappingApplier {

    private static final int MATCH_EXACT = 1;
    private static final int MATCH_PREFIX = 2;
    private static final int MATCH_REGEX = 3;
    private static final int MATCH_WHOLE_WORD = 4;
    private static final int PATTERN_FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    public MappingOutcome apply(String question, List<QueryTermMappingDO> mappings) {
        if (!StringUtils.hasText(question) || mappings == null || mappings.isEmpty()) {
            return new MappingOutcome(question, List.of());
        }

        List<String> applied = new ArrayList<>();
        String rewritten = question;
        for (QueryTermMappingDO rule : sortedRules(mappings)) {
            String next = applyRule(rewritten, rule);
            if (!Objects.equals(rewritten, next)) {
                applied.add(rule.getSourceTerm().strip() + " → " + rule.getTargetTerm().strip());
                rewritten = next;
            }
        }
        return new MappingOutcome(rewritten, applied);
    }

    private List<QueryTermMappingDO> sortedRules(List<QueryTermMappingDO> mappings) {
        return mappings.stream()
                .filter(Objects::nonNull)
                .filter(rule -> rule.getEnabled() == null || rule.getEnabled() == 1)
                .filter(rule -> StringUtils.hasText(rule.getSourceTerm())
                        && StringUtils.hasText(rule.getTargetTerm()))
                .sorted(Comparator
                        .comparing(QueryTermMappingDO::getPriority,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(QueryTermMappingDO::getUpdateTime,
                                Comparator.nullsLast(Comparator.<Date>reverseOrder())))
                .toList();
    }

    private String applyRule(String question, QueryTermMappingDO rule) {
        String source = rule.getSourceTerm().strip();
        String target = rule.getTargetTerm().strip();
        int matchType = rule.getMatchType() == null ? MATCH_EXACT : rule.getMatchType();
        try {
            return switch (matchType) {
                case MATCH_PREFIX -> applyPrefix(question, source, target);
                case MATCH_REGEX -> replaceAll(question, source, target);
                case MATCH_WHOLE_WORD -> applyWholeWord(question, source, target);
                case MATCH_EXACT -> applyExact(question, source, target);
                default -> question;
            };
        } catch (PatternSyntaxException e) {
            log.warn("忽略非法关键词映射正则，id={}, source={}", rule.getId(), source);
            return question;
        }
    }

    /**
     * 精确匹配替换问题中所有精确出现的源词。
     */
    private String applyExact(String question, String source, String target) {
        return applyLiteralSafely(question, source, target);
    }

    /**
     * 前缀匹配只替换问题开头，保留其余问题内容。
     */
    private String applyPrefix(String question, String source, String target) {
        if (question.length() < source.length()
                || !question.regionMatches(true, 0, source, 0, source.length())) {
            return question;
        }
        if (question.regionMatches(true, 0, target, 0, target.length())) {
            return question;
        }
        return target + question.substring(source.length());
    }

    /**
     * 整词匹配使用 Unicode 字母/数字边界，兼顾中英文混排。
     */
    private String applyWholeWord(String question, String source, String target) {
        String regex = "(?<![\\p{L}\\p{N}_])"
                + Pattern.quote(source)
                + "(?![\\p{L}\\p{N}_])";
        return replaceAll(question, regex, target);
    }

    private String replaceAll(String question, String regex, String target) {
        return Pattern.compile(regex, PATTERN_FLAGS)
                .matcher(question)
                .replaceAll(Matcher.quoteReplacement(target));
    }

    /**
     * 不复用 String.replace，避免目标词本身包含源词时被反复替换为重复文本。
     */
    private String applyLiteralSafely(String question, String source, String target) {
        StringBuilder result = new StringBuilder(question.length());
        int cursor = 0;
        while (cursor < question.length()) {
            int hit = question.indexOf(source, cursor);
            if (hit < 0) {
                result.append(question, cursor, question.length());
                break;
            }
            result.append(question, cursor, hit);
            if (isInsideExistingTarget(question, hit, source, target)) {
                // 前面的文本已经包含目标词前缀，这里只补齐当前位置的源词。
                result.append(source);
                cursor = hit + source.length();
            } else {
                result.append(target);
                cursor = hit + source.length();
            }
        }
        return result.toString();
    }

    private boolean isInsideExistingTarget(String question, int hit, String source, String target) {
        int sourceOffset = target.indexOf(source);
        if (sourceOffset < 0 || hit < sourceOffset) {
            return false;
        }
        int targetStart = hit - sourceOffset;
        return targetStart + target.length() <= question.length()
                && question.regionMatches(targetStart, target, 0, target.length());
    }

    public record MappingOutcome(String rewrittenQuestion, List<String> appliedMappings) {
        public MappingOutcome {
            appliedMappings = appliedMappings == null ? List.of() : List.copyOf(appliedMappings);
        }
    }
}
