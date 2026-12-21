package com.activityassistant.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulingConfigTest {
    @EnableScheduling
    static class SchedulingEnabled {}

    @Test
    void blockedWorkerDoesNotDelayIndependentFixedDelayTask() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(SchedulingEnabled.class, SchedulingConfig.class)
                .withPropertyValues("spring.threads.virtual.enabled=true", "spring.task.scheduling.pool.size=2")
                .run(context -> {
                    TaskScheduler scheduler = context.getBean(TaskScheduler.class);
                    var started = new CountDownLatch(1);
                    var release = new CountDownLatch(1);
                    var heartbeat = new CountDownLatch(1);
                    try {
                        scheduler.scheduleWithFixedDelay(() -> {
                            started.countDown();
                            try {
                                release.await();
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            }
                        }, Duration.ofSeconds(30));
                        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                        scheduler.scheduleWithFixedDelay(heartbeat::countDown, Duration.ofSeconds(30));
                        assertThat(heartbeat.await(5, TimeUnit.SECONDS))
                                .as("慢作业等待期间，独立的心跳任务仍应执行").isTrue();
                    } finally {
                        release.countDown();
                    }
                });
    }
}
