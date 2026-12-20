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

// 指定 workspace.redis.port 后连接本机隔离 Redis，实际执行 Lua、过期和并发逻辑。
@EnabledIfSystemProperty(named="workspace.redis.port", matches="[0-9]+")
class SharedStoreRedisTest {
    // 一次测试依次覆盖查询异常、并发命中、过期重建、锁所有权变化和清理。
    @Test void cachePublishesOnceRecoversFromFailuresAndExpires() throws Exception {
        var factory = new LettuceConnectionFactory("127.0.0.1",Integer.getInteger("workspace.redis.port"));
        factory.afterPropertiesSet();
        // 每次生成唯一测试键，并与生产代码保持相同的数据键和锁键关系，避免清理其他数据。
        String key = "qa-" + UUID.randomUUID();
        String name = "aa:v2:{" + key + "}";
        var redis = new StringRedisTemplate(factory);
        var cache = new SharedStore(redis,new ObjectMapper(),true);
        // 用原子计数器记录真正执行 loader 的次数，不能把八个请求都返回结果误认为缓存生效。
        var loads = new AtomicInteger();
        Supplier<List<Map<String,Object>>> load = () -> {
            loads.incrementAndGet();
            return List.of(Map.of("code","ready"));
        };
        try {
            // 让查询主动抛错，断言异常传给调用方且锁已经释放，后面的请求可以立即重试。
            assertThatThrownBy(() -> cache.rows(key,60,() -> { throw new IllegalStateException("loader"); }))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(redis.hasKey(name + ":load")).isFalse();
            // 八个虚拟线程读取同一键，全部都应取得相同内容。快速查询场景下只需回源一次。
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var tasks = java.util.stream.IntStream.range(0,8)
                        .mapToObj(i -> executor.submit(() -> cache.rows(key,60,load))).toList();
                for (var task : tasks) assertThat(task.get().getFirst()).containsEntry("code","ready");
            }
            assertThat(loads.get()).isEqualTo(1);
            // 允许测量时消耗少量时间，并验证随机过期时间没有超出设计上限。
            assertThat(redis.getExpire(name)).isBetween(58L,89L);
            // 主动使旧值到期，再用空列表回填，验证空结果使用更短的有效期。
            redis.expire(name, Duration.ZERO);
            assertThat(cache.rows(key,600,List::of)).isEmpty();
            assertThat(redis.getExpire(name)).isBetween(13L,15L);
            // 在加载过程中模拟锁已被另一请求接管。旧持有者不得写入旧数据，也不得删掉新锁。
            redis.delete(name);
            cache.rows(key,60,() -> {
                redis.opsForValue().set(name + ":load","new-owner",Duration.ofSeconds(10));
                return load.get();
            });
            assertThat(redis.hasKey(name)).isFalse();
            assertThat(redis.opsForValue().get(name + ":load")).isEqualTo("new-owner");
        } finally {
            // 无论断言是否通过，都仅删除本轮的两个随机键并关闭连接工厂。
            redis.delete(List.of(name,name + ":load"));
            factory.destroy();
        }
    }
}
