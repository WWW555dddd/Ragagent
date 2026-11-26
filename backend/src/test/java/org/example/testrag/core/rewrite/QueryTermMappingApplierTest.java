package org.example.testrag.core.rewrite;

import org.example.testrag.dao.entity.QueryTermMappingDO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QueryTermMappingApplierTest {

    private final QueryTermMappingApplier applier = new QueryTermMappingApplier();

    @Test
    void shouldApplyExactPrefixRegexAndWholeWordMappings() {
        List<QueryTermMappingDO> mappings = List.of(
                rule("花呗", "蚂蚁花呗", 1, 10),
                rule("花呗分期", "蚂蚁花呗分期", 2, 20),
                rule("^(忘记|找回)密码$", "找回密码流程", 3, 30),
                rule("客服", "人工客服", 4, 40));

        assertThat(applier.apply("请介绍花呗", mappings).rewrittenQuestion()).isEqualTo("请介绍蚂蚁花呗");
        assertThat(applier.apply("请介绍蚂蚁花呗", mappings).rewrittenQuestion())
                .isEqualTo("请介绍蚂蚁花呗");
        assertThat(applier.apply("花呗分期怎么开通？", mappings).rewrittenQuestion())
                .isEqualTo("蚂蚁花呗分期怎么开通？");
        assertThat(applier.apply("忘记密码", mappings).rewrittenQuestion()).isEqualTo("找回密码流程");
        assertThat(applier.apply("请联系 客服！", mappings).rewrittenQuestion()).isEqualTo("请联系 人工客服！");
    }

    @Test
    void shouldIgnoreDisabledRulesAndContinueAfterInvalidRegex() {
        QueryTermMappingDO disabled = rule("花呗", "蚂蚁花呗", 1, 10);
        disabled.setEnabled(0);
        List<QueryTermMappingDO> mappings = List.of(
                disabled,
                rule("[invalid", "错误目标", 3, 20),
                rule("客服", "人工客服", 4, 30));

        String rewritten = applier.apply("联系 客服", mappings).rewrittenQuestion();

        assertThat(rewritten).isEqualTo("联系 人工客服");
    }

    private QueryTermMappingDO rule(String source, String target, int matchType, int priority) {
        return QueryTermMappingDO.builder()
                .id(String.valueOf(priority))
                .sourceTerm(source)
                .targetTerm(target)
                .matchType(matchType)
                .priority(priority)
                .enabled(1)
                .build();
    }
}
