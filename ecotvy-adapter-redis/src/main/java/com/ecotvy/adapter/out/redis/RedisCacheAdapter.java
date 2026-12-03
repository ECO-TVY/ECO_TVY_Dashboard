package com.ecotvy.adapter.out.redis;

import com.ecotvy.application.port.out.CachePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class RedisCacheAdapter implements CachePort {

    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;

    @Override
    @SuppressWarnings("unchecked")
    public <T> T get(String key, Class<T> type) {
        try {
            Object value = redisTemplate.opsForValue().get(key);
            if (value == null) {
                return null;
            }

            // put()은 항상 JSON 문자열로 저장하므로 문자열은 먼저 JSON으로 푼다.
            // (isInstance를 먼저 검사하면 String 타입 값이 '"v1.0.0"'처럼 따옴표가 붙은 채 반환됨)
            if (value instanceof String json) {
                return objectMapper.readValue(json, type);
            }

            if (type.isInstance(value)) {
                return (T) value;
            }

            return objectMapper.convertValue(value, type);
        } catch (Exception e) {
            log.error("Failed to get value from cache: {}", key, e);
            return null;
        }
    }

    @Override
    public void put(String key, Object value, long ttlSeconds) {
        try {
            String jsonValue = objectMapper.writeValueAsString(value);
            redisTemplate.opsForValue().set(key, jsonValue, ttlSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.error("Failed to put value to cache: {}", key, e);
        }
    }

    @Override
    public void evict(String key) {
        try {
            redisTemplate.delete(key);
        } catch (Exception e) {
            log.error("Failed to evict key from cache: {}", key, e);
        }
    }

    /**
     * KEYS 대신 SCAN으로 찾아 지운다.
     * KEYS는 전체 키를 한 번에 훑는 동안 Redis(단일 스레드)를 멈춰 다른 요청(로그인 제한·캐시)이 모두 대기한다.
     */
    @Override
    public void evictPattern(String pattern) {
        ScanOptions options = ScanOptions.scanOptions().match(pattern).count(500).build();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            List<String> batch = new ArrayList<>(500);
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() >= 500) {
                    redisTemplate.delete(batch);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                redisTemplate.delete(batch);
            }
        } catch (Exception e) {
            log.error("Failed to evict pattern from cache: {}", pattern, e);
        }
    }
}

