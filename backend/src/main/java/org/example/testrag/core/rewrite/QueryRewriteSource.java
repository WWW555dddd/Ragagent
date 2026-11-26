package org.example.testrag.core.rewrite;

/**
 * 本次关键词改写的规则来源。
 */
public enum QueryRewriteSource {

    /** 命中问题级 Redis 缓存。 */
    QUERY_CACHE,

    /** Redis 中存在全量映射缓存，在应用侧匹配。 */
    MAPPING_CACHE,

    /** Redis 无缓存，本次从数据库加载规则。 */
    DATABASE
}
