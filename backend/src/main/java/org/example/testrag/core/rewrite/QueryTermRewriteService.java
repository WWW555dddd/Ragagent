package org.example.testrag.core.rewrite;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.dao.entity.QueryTermMappingDO;
import org.example.testrag.dao.mapper.QueryTermMappingMapper;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 问答关键词改写：问题级 Redis 缓存 → 全量映射 Redis 缓存 → 数据库。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueryTermRewriteService implements QueryRewriteService {

    private final QueryTermMappingMapper queryTermMappingMapper;
    private final QueryTermMappingCacheManager cacheManager;
    private final QueryTermMappingApplier mappingApplier;

    @Override
    public QueryRewriteResult rewrite(String question) {
        String normalizedQuestion = question == null ? "" : question.strip();

        String cachedRewrite = cacheManager.getRewriteFromCache(normalizedQuestion);
        if (cachedRewrite != null) {
            return new QueryRewriteResult(
                    normalizedQuestion,
                    cachedRewrite,
                    List.of(),
                    QueryRewriteSource.QUERY_CACHE);
        }

        List<QueryTermMappingDO> mappings = cacheManager.getMappingsFromCache();
        QueryRewriteSource source = QueryRewriteSource.MAPPING_CACHE;
        if (mappings == null) {
            mappings = queryTermMappingMapper.selectList(
                    Wrappers.lambdaQuery(QueryTermMappingDO.class)
                            .eq(QueryTermMappingDO::getEnabled, 1)
                            .orderByAsc(QueryTermMappingDO::getPriority)
                            .orderByDesc(QueryTermMappingDO::getUpdateTime));
            source = QueryRewriteSource.DATABASE;
            cacheManager.saveMappingsToCache(mappings);
        }

        QueryTermMappingApplier.MappingOutcome outcome = mappingApplier.apply(normalizedQuestion, mappings);
        cacheManager.saveRewriteToCache(normalizedQuestion, outcome.rewrittenQuestion());
        log.info("问题关键词改写完成，source={}, applied={}, original={}, rewritten={}",
                source,
                outcome.appliedMappings().size(),
                normalizedQuestion,
                outcome.rewrittenQuestion());
        return new QueryRewriteResult(
                normalizedQuestion,
                outcome.rewrittenQuestion(),
                outcome.appliedMappings(),
                source);
    }
}
