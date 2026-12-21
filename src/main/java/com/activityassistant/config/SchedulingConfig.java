package com.activityassistant.config;

import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
public class SchedulingConfig {
    // 虚拟线程模式下默认调度器会串行执行所有 fixedDelay 任务。
    // 沿用 spring.task.scheduling 配置，让慢作业不阻塞提醒扫描和心跳。
    @Bean
    ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.build();
    }
}
