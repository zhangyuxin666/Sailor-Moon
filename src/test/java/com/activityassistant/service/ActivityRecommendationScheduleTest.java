// 验证定时推荐可以使用 Flink 兴趣得分。

package com.activityassistant.service;

import com.activityassistant.mapper.BehaviorMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ActivityRecommendationScheduleTest {
    @Configuration
    @EnableScheduling
    static class SchedulerConfiguration {}

    @Test
    void cronAutomaticallyGeneratesRecommendationsUsingFlinkScores() throws InterruptedException {
        BehaviorMapper mapper = mock(BehaviorMapper.class);
        CountDownLatch generated = new CountDownLatch(1);
        when(mapper.tryRecommendationLock()).thenReturn(true);
        when(mapper.generate(any(LocalDate.class), eq(true))).thenAnswer(call -> {
            generated.countDown();
            return 1;
        });

        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("cron-test", Map.of(
                    "app.behavior.recommendation-cron", "*/1 * * * * *",
                    "app.behavior.stream-enabled", "true")));
            context.registerBean(BehaviorMapper.class, () -> mapper);
            context.register(SchedulerConfiguration.class, ActivityBehaviorService.class);
            context.refresh();
            assertThat(generated.await(5, TimeUnit.SECONDS)).isTrue();
        }

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var order = inOrder(mapper);
        order.verify(mapper, atLeastOnce()).tryRecommendationLock();
        order.verify(mapper, atLeastOnce()).clearRecommendations(today);
        order.verify(mapper, atLeastOnce()).generate(today, true);
    }
}
