package org.example.testrag.intent.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.testrag.intent.core.IntentNode;
import org.example.testrag.intent.core.IntentTreeCacheManager;
import org.example.testrag.intent.dao.entity.IntentNodeDO;
import org.example.testrag.intent.dao.mapper.IntentNodeMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IntentTreeRuntimeServiceTest {

    @Test
    void shouldUseRedisCacheWithoutQueryingDatabase() {
        IntentNodeMapper mapper = mock(IntentNodeMapper.class);
        IntentTreeCacheManager cache = mock(IntentTreeCacheManager.class);
        IntentNode cached = IntentNode.builder().id("cached").name("缓存意图").build();
        when(cache.getIntentTreeFromCache()).thenReturn(List.of(cached));

        IntentTreeRuntimeService service = new IntentTreeRuntimeService(
                mapper, cache, new ObjectMapper());

        assertThat(service.loadEnabledTree()).containsExactly(cached);
        verify(mapper, never()).selectList(any());
    }

    @Test
    void shouldBuildEnabledTreeAndCandidatesOnCacheMiss() {
        IntentNodeMapper mapper = mock(IntentNodeMapper.class);
        IntentTreeCacheManager cache = mock(IntentTreeCacheManager.class);
        when(cache.getIntentTreeFromCache()).thenReturn(null);
        when(mapper.selectList(any())).thenReturn(List.of(
                row("domain", "领域", 0, null, 0),
                row("category", "分类", 1, "domain", 0),
                row("topic", "主题", 2, "category", 0)));

        IntentTreeRuntimeService service = new IntentTreeRuntimeService(
                mapper, cache, new ObjectMapper());
        List<IntentCandidate> candidates = service.loadTopicCandidates();

        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).id()).isEqualTo("topic");
        assertThat(candidates.get(0).fullPath()).isEqualTo("领域 → 分类 → 主题");
        verify(cache).saveIntentTreeToCache(any());
    }

    private IntentNodeDO row(String code, String name, int level, String parent, int kind) {
        return IntentNodeDO.builder()
                .id("db-" + code)
                .intentCode(code)
                .name(name)
                .level(level)
                .parentCode(parent)
                .kind(kind)
                .enabled(1)
                .deleted(0)
                .collectionNames(List.of())
                .examples("[]")
                .sortOrder(level)
                .build();
    }
}
