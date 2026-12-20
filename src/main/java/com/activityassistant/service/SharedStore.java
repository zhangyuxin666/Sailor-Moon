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

/** 两个节点共用 Redis。密码登录计数决定是否允许尝试，列表缓存只影响查询速度，因此故障处理不同。 */
@Service
public class SharedStore {
    // 把 INCR 和首次设置 300 秒过期时间放在同一段 Lua 中执行，避免并发请求交错。
    // 只有第一次计数设置过期时间，反复失败不会不断延长这一个窗口。
    private static final DefaultRedisScript<Long> ATTEMPT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], 300) end
            return count
            """, Long.class);
    // Redis 保存字符串。Jackson 将列表序列化为 JSON，应用配置决定是否访问 Redis。
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final boolean enabled;

    // 由 Spring 注入连接模板和序列化器。直接启动且未设置 REDIS_ENABLED 时默认关闭共享存储。
    public SharedStore(StringRedisTemplate redis, ObjectMapper json, @Value("${REDIS_ENABLED:false}") boolean enabled) {
        this.redis = redis;
        this.json = json;
        this.enabled = enabled;
    }

    // AuthService 据此选择 Redis 计数或本地计数，同一次尝试只走一条路径。
    public boolean enabled() { return enabled; }

    // 校验密码前先占一个名额，多个节点同时收到请求时也共用前五次机会。
    public boolean limited(String key) {
        if (!enabled) return false;
        try {
            // key 已由来源地址和用户名计算摘要。第六次开始返回 true，调用方据此返回 429。
            return redis.execute(ATTEMPT, List.of("aa:login:" + key)) > 5;
        } catch (org.springframework.dao.DataAccessException ex) {
            // 已开启共享限流时，节点断连不能绕开统一计数，因此明确返回 503。
            throw new com.activityassistant.support.ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "登录限流服务暂不可用，请稍后重试");
        }
    }

    // 登录成功后仅清掉这一组来源和用户名的计数，不影响其他账号。
    public void clear(String key) {
        if (!enabled) return;
        try {
            redis.delete("aa:login:" + key);
        } catch (org.springframework.dao.DataAccessException ignored) {
            // 清理失败不改变本次密码校验结果。旧计数仍会在窗口结束时过期。
        }
    }

    // 发布脚本先比对随机持有者标识。锁过期后，慢请求不能覆盖新持有者写入的内容。
    // KEYS 依次是锁键和数据键。ARGV 依次是持有者标识、列表 JSON 和有效秒数。写入并解锁在同一脚本完成。
    private static final DefaultRedisScript<Long> PUBLISH = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[2], ARGV[2], 'EX', ARGV[3])
            redis.call('DEL', KEYS[1])
            return 1
            """, Long.class);
    // 异常退出时按持有者标识释放锁。直接 DEL 可能误删过期后其他请求刚获得的锁。
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

    /** 读取列表缓存。loader 是延迟执行的数据库查询，命中缓存时无需执行它。 */
    public List<Map<String,Object>> rows(String key, int seconds, Supplier<List<Map<String,Object>>> loader) {
        // 关闭缓存直接查库。权限和班级范围由 WorkspaceService 在调用此方法之前校验。
        if (!enabled) return loader.get();
        // 花括号内的部分是 Redis 哈希标签，保证数据键和锁键在集群模式下映射到同一槽位。
        String name = "aa:v2:{" + key + "}";
        String lock = name + ":load";
        // 每次调用生成独立标识，即便两个请求来自同一服务器也能分清谁持有锁。
        String owner = UUID.randomUUID().toString();
        boolean acquired = false;
        try {
            // 每轮先读缓存，争锁失败后最多休眠十次，每次 20 毫秒。网络耗时另计。
            for (int i = 0; i <= 10; i++) {
                String hit = redis.opsForValue().get(name);
                if (hit != null) return json.readValue(hit, new TypeReference<>() {});
                // setIfAbsent 对应带过期时间的 SET NX。只有键不存在才获得锁，三秒后自动释放以防进程退出。
                acquired = Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lock,owner,Duration.ofSeconds(3)));
                if (acquired || i == 10) break;
                Thread.sleep(20);
            }
        } catch (InterruptedException ex) {
            // 恢复中断标志，让上层仍能观察到线程被中断。
            Thread.currentThread().interrupt();
        } catch (org.springframework.dao.DataAccessException | java.io.IOException ignored) {
            // 连接异常或缓存 JSON 无法解析时，未持锁的请求直接回源，不写回缓存。
        }
        // 等待超时也可以自行查库。此策略限制等待时间，慢查询时仍可能有多个请求回源。
        if (!acquired) return loader.get();
        boolean published = false;
        try {
            // 再读一次。首次 GET 未命中到成功加锁之间，上一位持有者可能已写好数据并释放锁。
            try {
                String hit = redis.opsForValue().get(name);
                if (hit != null) return json.readValue(hit, new TypeReference<>() {});
            } catch (org.springframework.dao.DataAccessException | java.io.IOException ignored) {
                // 二次读取失败时，以接下来的数据库查询结果为准。
            }
            // 只有走到这里才由持锁者执行查询。查询抛错时 finally 仍负责尝试解锁。
            var rows = loader.get();
            // 空列表仅缓存 15 秒，降低重复空查成本。正常结果随机多保留 0 至 29 秒，错开集中到期时间。
            int ttl = rows.isEmpty() ? 15 : seconds + ThreadLocalRandom.current().nextInt(30);
            try {
                // 只有脚本返回 1 才表示写入并释放了锁。返回 0 说明锁已失效，当前查询结果仍可交给调用方。
                published = Long.valueOf(1).equals(redis.execute(PUBLISH,List.of(lock,name),
                        owner,json.writeValueAsString(rows),Integer.toString(ttl)));
            } catch (org.springframework.dao.DataAccessException | java.io.IOException ignored) {
                // 写缓存失败时仍然返回已经查到的业务数据，不让缓存故障变成列表故障。
            }
            return rows;
        } finally {
            // 二次读取命中、数据库异常或发布失败都会走到这里。正常发布已解锁，无需再访问 Redis。
            if (!published) {
                try {
                    redis.execute(RELEASE,List.of(lock),owner);
                } catch (org.springframework.dao.DataAccessException ignored) {
                    // Redis 暂时不可用时由锁自身的三秒有效期兜底。
                }
            }
        }
    }
}
