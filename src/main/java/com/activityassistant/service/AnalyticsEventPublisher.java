// 发布大屏事件，RabbitMQ 不可用时触发本机刷新。

package com.activityassistant.service;

import com.activityassistant.config.RabbitEventConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Publishes dashboard invalidation events and falls back locally if RabbitMQ is unavailable. */
@Service
public class AnalyticsEventPublisher {
    private static final Logger log = LoggerFactory.getLogger(AnalyticsEventPublisher.class);

    private final RabbitTemplate rabbit;
    private final AnalyticsStreamService stream;
    private final boolean rabbitEnabled;

    public AnalyticsEventPublisher(RabbitTemplate rabbit,
                                   AnalyticsStreamService stream,
                                   @Value("${app.messaging.rabbit-enabled:true}") boolean rabbitEnabled) {
        this.rabbit = rabbit;
        this.stream = stream;
        this.rabbitEnabled = rabbitEnabled;
    }

    // 生产者：仅发布统计已变化的通知，不发送完整大屏数据；消费者收到后重新查询。
    public void publishChange(String sourceTable) {
        // 未启用队列或发布失败时，只刷新本实例上的浏览器连接。
        if (!rabbitEnabled) {
            stream.requestBroadcast();
            return;
        }
        try {
            rabbit.convertAndSend(RabbitEventConfig.EXCHANGE,
                    RabbitEventConfig.ANALYTICS_ROUTING_KEY, sourceTable == null ? "unknown" : sourceTable);
        } catch (AmqpException failure) {
            log.warn("RabbitMQ unavailable; broadcasting analytics update locally: {}", failure.getMessage());
            stream.requestBroadcast();
        }
    }
}
