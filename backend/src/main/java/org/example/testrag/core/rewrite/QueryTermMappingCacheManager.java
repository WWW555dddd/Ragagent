package org.example.testrag.core.rewrite;

import cn.hutool.crypto.digest.DigestUtil;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.dao.entity.QueryTermMappingDO;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 术语映射 Redis 缓存管理器
 *
 * <p>缓存所有生效的术语映射规则，供检索改写链路快速查询；
 * 缓存 key 固定，过期时间 7 天；写操作后主动清缓存，下次查询触发回源。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QueryTermMappingCacheManager {

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    private static final String MAPPINGS_CACHE_KEY = "testrag:query-term:mappings";
    private static final String REWRITE_CACHE_KEY = "testrag:query-term:rewrites";
    private static final long CACHE_EXPIRE_DAYS = 7;

    /**
     * 从 Redis 读取术语映射缓存
     *
     * @return 缓存的映射列表；缓存不存在或反序列化失败返回 null
     */
    public List<QueryTermMappingDO> getMappingsFromCache() {
        try {
            String cacheJson = stringRedisTemplate.opsForValue().get(MAPPINGS_CACHE_KEY);
            if (cacheJson == null) {
                log.info("术语映射缓存不存在，需要从数据库加载");
                return null;
            }
            return objectMapper.readValue(cacheJson, new TypeReference<List<QueryTermMappingDO>>() {});
        } catch (Exception e) {
            log.error("从 Redis 读取术语映射缓存失败", e);
            return null;
        }
    }

    /**
     * 将术语映射写入 Redis 缓存（覆盖）
     *
     * @param mappings 要缓存的映射列表
     */
    public void saveMappingsToCache(List<QueryTermMappingDO> mappings) {
        try {
            String cacheJson = objectMapper.writeValueAsString(mappings);
            stringRedisTemplate.opsForValue().set(
                    MAPPINGS_CACHE_KEY, cacheJson, CACHE_EXPIRE_DAYS, TimeUnit.DAYS);
            log.info("术语映射已保存到 Redis 缓存，共 {} 条规则", mappings.size());
        } catch (Exception e) {
            log.error("保存术语映射到 Redis 缓存失败", e);
        }
    }

    /**
     * 查询某个问题最近一次的关键词改写结果。
     *
     * @return 命中时返回改写后的问题；未命中或 Redis 异常返回 null
     */
    public String getRewriteFromCache(String question) {
        try {
            Object value = stringRedisTemplate.opsForHash()
                    .get(REWRITE_CACHE_KEY, rewriteField(question));
            return value == null ? null : value.toString();
        } catch (Exception e) {
            log.error("从 Redis 读取问题改写缓存失败", e);
            return null;
        }
    }

    /**
     * 缓存问题改写结果。字段按问题 SHA-256 命名，避免超长原始问题直接进入 Redis key。
     */
    public void saveRewriteToCache(String question, String rewrittenQuestion) {
        try {
            stringRedisTemplate.opsForHash()
                    .put(REWRITE_CACHE_KEY, rewriteField(question), rewrittenQuestion);
            stringRedisTemplate.expire(REWRITE_CACHE_KEY, CACHE_EXPIRE_DAYS, TimeUnit.DAYS);
        } catch (Exception e) {
            log.error("保存问题改写缓存失败", e);
        }
    }

    /**
     * 清除术语映射缓存（写操作后调用，触发下次查询回源）
     */
    public void clearCache() {
        Long deleted = stringRedisTemplate.delete(List.of(MAPPINGS_CACHE_KEY, REWRITE_CACHE_KEY));
        log.info("术语映射与问题改写缓存已清理，删除 key 数: {}", deleted == null ? 0 : deleted);
    }

    private String rewriteField(String question) {
        return DigestUtil.sha256Hex(question == null ? "" : question);
    }
}
