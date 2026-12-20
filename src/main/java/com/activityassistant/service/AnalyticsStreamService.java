// 管理大屏 SSE 订阅、初始快照、合并刷新和心跳。

package com.activityassistant.service;

import com.activityassistant.security.AccountPrincipal;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 数据大屏的 SSE 通道：
 * - 每个浏览器持有一条连接，连接上记录它要看的范围（管理员 + 周期 + 班级）；
 * - 数据库变化经通知发布与消费链路调用 requestBroadcast，合并后重算并推送；
 * - 每 30 秒发送连接心跳；心跳不重新查询统计数据。
 */
@Service
public class AnalyticsStreamService {
    private static final Logger log = LoggerFactory.getLogger(AnalyticsStreamService.class);
    private static final long EMITTER_TIMEOUT = 0L;

    private final AnalyticsService analytics;
    private final List<Subscription> subscriptions = new CopyOnWriteArrayList<>();
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicBoolean broadcastPending = new AtomicBoolean();
    private final ScheduledExecutorService broadcastExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "analytics-sse-broadcast");
        thread.setDaemon(true);
        return thread;
    });

    public AnalyticsStreamService(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    @PreDestroy
    void stop() {
        broadcastExecutor.shutdownNow();
    }

    public SseEmitter subscribe(AccountPrincipal actor, int days, String classId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT);
        Subscription subscription = new Subscription(emitter, actor, days, classId);
        subscriptions.add(subscription);

        emitter.onCompletion(() -> subscriptions.remove(subscription));
        emitter.onTimeout(() -> {
            subscriptions.remove(subscription);
            emitter.complete();
        });
        emitter.onError(error -> subscriptions.remove(subscription));

        // 连上先给一份当前数据，避免等到下一次事件才有内容。
        push(subscription, true);
        return emitter;
    }

    /** 数据库变更后调用：立即重算并推给所有连接。 */
    // 300 毫秒合并窗口：短时间内的多次变化共用一次广播，降低重复查询开销。
    public void requestBroadcast() {
        // 将短时间内的变更合并成一次快照推送，避免连续写入触发多次统计查询。
        if (!broadcastPending.compareAndSet(false, true)) return;
        broadcastExecutor.schedule(() -> {
            broadcastPending.set(false);
            broadcast();
        }, 300, TimeUnit.MILLISECONDS);
    }

    private void broadcast() {
        if (subscriptions.isEmpty()) return;
        for (Subscription subscription : subscriptions) {
            push(subscription, false);
        }
    }

    /** 每 30 秒发送 ping 保持连接并清理断开的订阅，不推送统计快照。 */
    // 定时维护 SSE 长连接，让连接状态可以持续检测。
    @Scheduled(fixedDelay = 30_000)
    void heartbeat() {
        for (Subscription subscription : subscriptions) {
            try {
                subscription.emitter().send(SseEmitter.event().comment("ping"));
            } catch (IOException | IllegalStateException disconnected) {
                subscriptions.remove(subscription);
                subscription.emitter().complete();
            }
        }
    }

    private void push(Subscription subscription, boolean initial) {
        try {
            // 按每条连接的管理员权限、班级和周期重新查询，再用 SSE 推送完整快照。
            Map<String, Object> snapshot = analytics.overview(
                    subscription.actor(), subscription.days(), subscription.classId());
            SseEmitter.SseEventBuilder event = SseEmitter.event()
                    .id(String.valueOf(sequence.incrementAndGet()))
                    .name("snapshot")
                    .data(snapshot);
            subscription.emitter().send(event);
        } catch (IOException | IllegalStateException disconnected) {
            subscriptions.remove(subscription);
            subscription.emitter().complete();
            log.debug("analytics sse connection closed: {}", disconnected.getMessage());
        } catch (RuntimeException failure) {
            log.warn("analytics sse push failed", failure);
            if (initial) {
                subscription.emitter().completeWithError(failure);
                subscriptions.remove(subscription);
            }
        }
    }

    private record Subscription(SseEmitter emitter, AccountPrincipal actor, int days, String classId) {
    }
}
