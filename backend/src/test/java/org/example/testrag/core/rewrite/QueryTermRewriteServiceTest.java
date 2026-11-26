package org.example.testrag.core.rewrite;

import org.example.testrag.dao.entity.QueryTermMappingDO;
import org.example.testrag.dao.mapper.QueryTermMappingMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QueryTermRewriteServiceTest {

    @Test
    void shouldReturnQuestionCacheWithoutQueryingDatabase() {
        QueryTermMappingMapper mapper = mock(QueryTermMappingMapper.class);
        QueryTermMappingCacheManager cache = mock(QueryTermMappingCacheManager.class);
        when(cache.getRewriteFromCache("客服")).thenReturn("人工客服");

        QueryTermRewriteService service = new QueryTermRewriteService(
                mapper, cache, new QueryTermMappingApplier());
        QueryRewriteResult result = service.rewrite("客服");

        assertThat(result.rewrittenQuestion()).isEqualTo("人工客服");
        assertThat(result.source()).isEqualTo(QueryRewriteSource.QUERY_CACHE);
        verify(mapper, never()).selectList(any());
    }

    @Test
    void shouldLoadDatabaseAndWriteBothRedisCachesOnMiss() {
        QueryTermMappingMapper mapper = mock(QueryTermMappingMapper.class);
        QueryTermMappingCacheManager cache = mock(QueryTermMappingCacheManager.class);
        QueryTermMappingDO mapping = QueryTermMappingDO.builder()
                .id("1")
                .sourceTerm("花呗分期")
                .targetTerm("蚂蚁花呗分期")
                .matchType(2)
                .priority(10)
                .enabled(1)
                .build();
        when(cache.getRewriteFromCache("花呗分期怎么开通？")).thenReturn(null);
        when(cache.getMappingsFromCache()).thenReturn(null);
        when(mapper.selectList(any())).thenReturn(List.of(mapping));

        QueryTermRewriteService service = new QueryTermRewriteService(
                mapper, cache, new QueryTermMappingApplier());
        QueryRewriteResult result = service.rewrite("花呗分期怎么开通？");

        assertThat(result.rewrittenQuestion()).isEqualTo("蚂蚁花呗分期怎么开通？");
        assertThat(result.source()).isEqualTo(QueryRewriteSource.DATABASE);
        assertThat(result.appliedMappings()).hasSize(1);
        verify(cache).saveMappingsToCache(List.of(mapping));
        verify(cache).saveRewriteToCache("花呗分期怎么开通？", "蚂蚁花呗分期怎么开通？");
    }
}
