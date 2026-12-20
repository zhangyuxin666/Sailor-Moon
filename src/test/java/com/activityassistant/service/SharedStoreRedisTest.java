package com.activityassistant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.*;

@EnabledIfSystemProperty(named="workspace.redis.port", matches="[0-9]+")
class SharedStoreRedisTest {
    @Test void cachePublishesOnceRecoversFromFailuresAndExpires() throws Exception {
        var factory = new LettuceConnectionFactory("127.0.0.1",Integer.getInteger("workspace.redis.port"));
        factory.afterPropertiesSet();
        String key = "qa-" + UUID.randomUUID();
        String name = "aa:v2:{" + key + "}";
        var redis = new StringRedisTemplate(factory);
        var cache = new SharedStore(redis,new ObjectMapper(),true);
        var loads = new AtomicInteger();
        Supplier<List<Map<String,Object>>> load = () -> {
            loads.incrementAndGet();
            return List.of(Map.of("code","ready"));
        };
        try {
            assertThatThrownBy(() -> cache.rows(key,60,() -> { throw new IllegalStateException("loader"); }))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(redis.hasKey(name + ":load")).isFalse();
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var tasks = java.util.stream.IntStream.range(0,8)
                        .mapToObj(i -> executor.submit(() -> cache.rows(key,60,load))).toList();
                for (var task : tasks) assertThat(task.get().getFirst()).containsEntry("code","ready");
            }
            assertThat(loads.get()).isEqualTo(1);
            assertThat(redis.getExpire(name)).isBetween(58L,89L);
            redis.expire(name, Duration.ZERO);
            assertThat(cache.rows(key,600,List::of)).isEmpty();
            assertThat(redis.getExpire(name)).isBetween(13L,15L);
            redis.delete(name);
            cache.rows(key,60,() -> {
                redis.opsForValue().set(name + ":load","new-owner",Duration.ofSeconds(10));
                return load.get();
            });
            assertThat(redis.hasKey(name)).isFalse();
            assertThat(redis.opsForValue().get(name + ":load")).isEqualTo("new-owner");
        } finally {
            redis.delete(List.of(name,name + ":load"));
            factory.destroy();
        }
    }
}
