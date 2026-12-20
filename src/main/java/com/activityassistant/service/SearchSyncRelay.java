package com.activityassistant.service;

import com.activityassistant.config.SearchProperties;
import com.activityassistant.mapper.SearchIndexMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * CDC-style relay for PostgreSQL. It consumes committed change events from the
 * outbox in the same role that Canal plays for a MySQL binlog source.
 */
//后台同步器定时读到outbox，把数据同步到ES，失败后可以重试
//应为canal主要处理MySQL binlog 本项目使用的是postgreSQL，所以这里用postgreSQl触发器加outbox承担cdc同步角色
@Service
public class SearchSyncRelay {
    private static final Logger log = LoggerFactory.getLogger(SearchSyncRelay.class);
    private final SearchIndexMapper events;
    private final SearchIndexService index;
    private final SearchProperties properties;

    public SearchSyncRelay(SearchIndexMapper events, SearchIndexService index, SearchProperties properties) {
        this.events = events;
        this.index = index;
        this.properties = properties;
    }

    @Scheduled(initialDelayString = "${app.search.sync-initial-delay-millis:5000}",
            fixedDelayString = "${app.search.sync-poll-millis:2000}")
    public void relay() {
        if (!properties.isEnabled()) return;
        List<Map<String, Object>> pending = events.pendingEvents(Math.max(1, properties.getSyncBatchSize()));
        for (Map<String, Object> event : pending) {
            long id = ((Number) event.get("id")).longValue();
            if (events.claimEvent(id) != 1) continue;
            try {
                String type = String.valueOf(event.get("aggregate_type"));
                String aggregateId = String.valueOf(event.get("aggregate_id"));
                //默认每 2 秒检查一次 pending 任务：
                if ("knowledge".equals(type)) {
                    index.syncKnowledge(aggregateId);
                } else if ("activity".equals(type)) {
                    index.syncActivity(aggregateId);
                } else if ("class".equals(type)) {
                    index.syncClass(aggregateId);
                } else if ("task".equals(type)) {
                    index.syncTask(aggregateId);
                } else if ("todo".equals(type)) {
                    index.syncTodo(aggregateId);
                } else if ("template".equals(type)) {
                    index.syncTemplate(aggregateId);
                }
                events.completeEvent(id);
            } catch (RuntimeException exception) {
                log.warn("Search synchronization event {} failed: {}", id, exception.getMessage());
                events.failEvent(id, error(exception));
            }
        }
    }

    private String error(RuntimeException exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) message = exception.getClass().getSimpleName();
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
