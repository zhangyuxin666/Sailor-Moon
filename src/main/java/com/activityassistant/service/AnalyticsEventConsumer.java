// 消费大屏刷新事件，触发当前实例 SSE 广播。

package com.activityassistant.service;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Consumes invalidation events and refreshes the SSE clients connected to this API instance. */
@Service
@ConditionalOnProperty(name = "app.messaging.rabbit-enabled", havingValue = "true", matchIfMissing = true)
public class AnalyticsEventConsumer {
    private final AnalyticsStreamService stream;

    public AnalyticsEventConsumer(AnalyticsStreamService stream) {
        this.stream = stream;
    }

    // 消费者：收到刷新通知后请求重新统计，消息本身不用于累加指标。
    // 接收跨实例的大屏更新通知，交给当前实例刷新其 SSE 客户端。
    @RabbitListener(queues = "#{analyticsEventsQueue.name}")
    public void onAnalyticsChanged(String sourceTable) {
        stream.requestBroadcast();
    }
}
