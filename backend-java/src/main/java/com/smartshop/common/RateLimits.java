package com.smartshop.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class RateLimits {
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local total = redis.call('INCR', KEYS[1])
            if total == 1 then redis.call('EXPIRE', KEYS[1], 120) end
            return total
            """, Long.class);
    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final Clock clock;
    private final ConcurrentHashMap<String, Integer> local = new ConcurrentHashMap<>();
    private long activeMinute;

    public RateLimits(StringRedisTemplate redis, @Value("${smartshop.redis-enabled}") boolean enabled, Clock clock) {
        this.redis = redis;
        this.enabled = enabled;
        this.clock = clock;
    }

    public void check(String namespace, String identity, int limit) {
        long minute = clock.instant().getEpochSecond() / 60;
        long count = enabled
                ? redis.execute(INCREMENT, List.of("smartshop:limit:" + namespace + ":" + identity + ":" + minute))
                : localCount(namespace + ":" + identity, minute);
        if (count > limit) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT", "请求过于频繁，请稍后重试");
        }
    }

    private synchronized int localCount(String key, long minute) {
        if (minute != activeMinute) {
            local.clear();
            activeMinute = minute;
        }
        if (local.size() >= 10_000 && !local.containsKey(key)) {
            return Integer.MAX_VALUE;
        }
        return local.merge(key, 1, Integer::sum);
    }
}
