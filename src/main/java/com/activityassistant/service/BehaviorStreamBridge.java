// 向 Kafka 发布待发送行为事件并消费 Flink 窗口结果入库。

package com.activityassistant.service;

import com.activityassistant.entity.InterestWindow;
import com.activityassistant.mapper.BehaviorStreamMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@ConditionalOnProperty(name = "app.behavior.stream-enabled", havingValue = "true")
public class BehaviorStreamBridge {
    private final BehaviorStreamMapper mapper;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    public BehaviorStreamBridge(BehaviorStreamMapper mapper, KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.mapper = mapper;
        this.kafka = kafka;
        this.json = json;
    }

    // 定时发送数据库中的待发布事件，成功确认后标记。
    // 发送后事务回滚可能重发，因此下游需要按事件编号去重。
    // 定时把数据库中的行为事件转发到 Kafka，供 Flink 持续消费。
    @Scheduled(fixedDelay = 5_000)
    @Transactional(rollbackFor = Exception.class)
    public void publish() throws Exception {
        if (!mapper.tryPublisherLock()) return;
        var events = mapper.unpublished();
        for (var event : events) {
            String accountId = (String) event.get("account_id");
            send(accountId, event);
            mapper.acknowledge(accountId, (String) event.get("event_id"));
        }
        // 空闲时推进事件时间以结算窗口，该事件不参与兴趣评分。
        if (events.isEmpty()) {
            send("", Map.of("event_type", "watermark", "event_time_ms", Instant.now().toEpochMilli()));
        }
    }

    private void send(String key, Map<String, Object> event) throws Exception {
        kafka.send("activity-behavior", key, json.writeValueAsString(event)).get(5, TimeUnit.SECONDS);
    }

    // 消费完整窗口结果，按用户、类别和窗口时间覆盖写入。
    @KafkaListener(topics = "activity-interest-windows", groupId = "sailor-moon-interest-writeback")
    public void writeWindow(String payload) throws Exception {
        JsonNode row = json.readTree(payload);
        mapper.saveWindow(new InterestWindow(
                row.required("account_id").asText(), row.required("category").asText(),
                LocalDateTime.parse(row.required("window_start").asText().replace(' ', 'T')),
                row.required("view_count").asLong(), row.required("dwell_ms").asLong(),
                row.required("share_clicks").asLong(), row.required("score").asLong()));
    }
}
