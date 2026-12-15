package com.activityassistant.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

@Service
public class SharedStore {
    private static final DefaultRedisScript<Long> ATTEMPT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], 300) end
            return count
            """, Long.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final boolean enabled;

    public SharedStore(StringRedisTemplate redis, ObjectMapper json, @Value("${REDIS_ENABLED:false}") boolean enabled) {
        this.redis = redis;
        this.json = json;
        this.enabled = enabled;
    }

    public boolean enabled() { return enabled; }

    // Reserve a slot before verifying a password, so concurrent nodes share the limit.
    public boolean limited(String key) {
        if (!enabled) return false;
        try {
            return redis.execute(ATTEMPT, List.of("aa:login:" + key)) > 5;
        } catch (org.springframework.dao.DataAccessException ex) {
            throw new com.activityassistant.support.ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "登录限流服务暂不可用，请稍后重试");
        }
    }

    public void clear(String key) {
        if (!enabled) return;
        try {
            redis.delete("aa:login:" + key);
        } catch (org.springframework.dao.DataAccessException ignored) {
            // The counter also expires independently after five minutes.
        }
    }

    public List<Map<String,Object>> rows(String key, int seconds, Supplier<List<Map<String,Object>>> loader) {
        if (!enabled) return loader.get();
        String name = "aa:v1:" + key;
        try {
            for (int i = 0; i < 5; i++) {
                String hit = redis.opsForValue().get(name);
                if (hit != null) return json.readValue(hit, new TypeReference<>() {});
                if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(name + ":load", "1", Duration.ofSeconds(2)))) break;
                Thread.sleep(20);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return loader.get();
        } catch (org.springframework.dao.DataAccessException | java.io.IOException ex) {
            return loader.get();
        }
        var rows = loader.get();
        int ttl = rows.isEmpty() ? 15 : seconds + ThreadLocalRandom.current().nextInt(30);
        try {
            redis.opsForValue().set(name, json.writeValueAsString(rows), Duration.ofSeconds(ttl));
        } catch (org.springframework.dao.DataAccessException | java.io.IOException ignored) {
            // A cache outage must not hide the database result.
        }
        return rows;
    }
}
