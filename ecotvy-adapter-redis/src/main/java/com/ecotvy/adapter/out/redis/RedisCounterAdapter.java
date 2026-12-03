package com.ecotvy.adapter.out.redis;

import com.ecotvy.application.port.out.CounterPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Redis 고정 창 카운터.
 *
 * INCR과 EXPIRE를 따로 보내면 그 사이에 서버가 죽었을 때 만료 없는 키가 남아 영구 잠금이 될 수 있으므로
 * Lua 스크립트로 한 번에(원자적으로) 실행한다. 여러 서버 인스턴스가 같은 Redis를 쓰면 제한도 공유된다.
 *
 * Redis 장애 시 0을 반환한다 (fail-open, CounterPort 참고).
 */
@Slf4j
@Component
public class RedisCounterAdapter implements CounterPort {

    private static final RedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) "
                    + "if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
                    + "return c",
            Long.class);

    private static final String PREFIX = "counter:";

    private final StringRedisTemplate redis;

    public RedisCounterAdapter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public long increment(String key, Duration window) {
        try {
            Long value = redis.execute(INCR_WITH_TTL, List.of(PREFIX + key), String.valueOf(window.toMillis()));
            return value == null ? 0 : value;
        } catch (Exception e) {
            log.warn("Counter unavailable (fail-open): increment {} ({})", key, e.getMessage());
            return 0;
        }
    }

    @Override
    public long get(String key) {
        try {
            String value = redis.opsForValue().get(PREFIX + key);
            return value == null ? 0 : Long.parseLong(value);
        } catch (Exception e) {
            log.warn("Counter unavailable (fail-open): get {} ({})", key, e.getMessage());
            return 0;
        }
    }

    @Override
    public Duration timeToLive(String key) {
        try {
            Long ms = redis.getExpire(PREFIX + key, TimeUnit.MILLISECONDS);
            return ms == null || ms <= 0 ? Duration.ZERO : Duration.ofMillis(ms);
        } catch (Exception e) {
            return Duration.ZERO;
        }
    }

    @Override
    public void reset(String key) {
        try {
            redis.delete(PREFIX + key);
        } catch (Exception e) {
            log.warn("Counter unavailable: reset {} ({})", key, e.getMessage());
        }
    }
}
