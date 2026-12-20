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

    // A slow former lock holder must never overwrite the newer holder's value.
    private static final DefaultRedisScript<Long> PUBLISH = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[2], ARGV[2], 'EX', ARGV[3])
            redis.call('DEL', KEYS[1])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

    public List<Map<String,Object>> rows(String key, int seconds, Supplier<List<Map<String,Object>>> loader) {
        if (!enabled) return loader.get();
        String name = "aa:v2:{" + key + "}";
        String lock = name + ":load";
        String owner = UUID.randomUUID().toString();
        boolean acquired = false;
        try {
            for (int i = 0; i <= 10; i++) {
                String hit = redis.opsForValue().get(name);
                if (hit != null) return json.readValue(hit, new TypeReference<>() {});
                acquired = Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lock,owner,Duration.ofSeconds(3)));
                if (acquired || i == 10) break;
                Thread.sleep(20);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (org.springframework.dao.DataAccessException | java.io.IOException ignored) {
            // Cache unavailable or value unreadable. Read through without publishing.
        }
        if (!acquired) return loader.get();
        boolean published = false;
        try {
            // The previous owner may have published between our first GET and SET NX.
            try {
                String hit = redis.opsForValue().get(name);
                if (hit != null) return json.readValue(hit, new TypeReference<>() {});
            } catch (org.springframework.dao.DataAccessException | java.io.IOException ignored) {
                // Rebuild from the authoritative source.
            }
            var rows = loader.get();
            int ttl = rows.isEmpty() ? 15 : seconds + ThreadLocalRandom.current().nextInt(30);
            try {
                published = Long.valueOf(1).equals(redis.execute(PUBLISH,List.of(lock,name),
                        owner,json.writeValueAsString(rows),Integer.toString(ttl)));
            } catch (org.springframework.dao.DataAccessException | java.io.IOException ignored) {
                // A cache outage must not hide the database result.
            }
            return rows;
        } finally {
            if (!published) {
                try {
                    redis.execute(RELEASE,List.of(lock),owner);
                } catch (org.springframework.dao.DataAccessException ignored) {
                    // Bounded by the lock TTL even if the connection was lost.
                }
            }
        }
    }
}
