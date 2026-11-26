package org.example.testrag.core.prompt;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 智能体提示词缓存管理器
 * <p>
 * 单 key 存全量 resolved Map，TTL 1 小时。缓存是加速层，故障降级直查 DB。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentPromptCacheManager {

    private static final String CACHE_KEY = "ragent:agent:resolved-prompts";
    private static final long TTL_HOURS = 1;

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 读缓存，未命中或反序列化失败返回 null（触发直查 DB）
     */
    public Map<String, String> getFromCache() {
        try {
            String json = stringRedisTemplate.opsForValue().get(CACHE_KEY);
            if (StrUtil.isBlank(json)) {
                return null;
            }
            return objectMapper.readValue(json, new TypeReference<Map<String, String>>() {});
        } catch (Exception e) {
            log.warn("读取智能体提示词缓存失败，降级直查 DB", e);
            return null;
        }
    }

    /**
     * 写缓存，失败只记 warn 不抛错（缓存故障不能拖垮主链路）
     */
    public void saveToCache(Map<String, String> resolved) {
        try {
            String json = objectMapper.writeValueAsString(resolved);
            stringRedisTemplate.opsForValue().set(CACHE_KEY, json, TTL_HOURS, TimeUnit.HOURS);
        } catch (Exception e) {
            log.warn("写入智能体提示词缓存失败", e);
        }
    }

    /**
     * 清缓存（delete / activate / savePrompt 后调用，事务方法体内）
     */
    public void clearCache() {
        stringRedisTemplate.delete(CACHE_KEY);
    }
}
