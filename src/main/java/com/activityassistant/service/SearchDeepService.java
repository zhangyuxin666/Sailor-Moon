package com.activityassistant.service;

import com.activityassistant.config.SearchProperties;
import com.activityassistant.integration.ElasticsearchClient;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Demonstrates deep pagination without a from/size offset. A unique rank field
 * enables search_after to jump directly beyond four million records.
 */
@Service
public class SearchDeepService {
    private static final Logger log = LoggerFactory.getLogger(SearchDeepService.class);
    private static final int MAX_SEED_COUNT = 20_000_000;
    private static final int SEED_BATCH_SIZE = 5_000;
    private static final String[] TOPICS = {"迎新", "志愿服务", "学术讲座", "班级团建", "劳动实践", "文体比赛"};

    private final ElasticsearchClient elasticsearch;
    private final ObjectMapper mapper;
    private final SearchProperties properties;
    private final AtomicBoolean seeding = new AtomicBoolean(false);
    private volatile long requestedCount;
    private volatile long indexedCount;
    private volatile String seedStatus = "idle";
    private volatile String seedError = "";
    private volatile Instant startedAt;
    private volatile Instant finishedAt;

    public SearchDeepService(ElasticsearchClient elasticsearch, ObjectMapper mapper, SearchProperties properties) {
        this.elasticsearch = elasticsearch;
        this.mapper = mapper;
        this.properties = properties;
    }

    public Map<String, Object> startSeed(AccountPrincipal actor, int count) {
        requireManager(actor);
        if (count < 10_000 || count > MAX_SEED_COUNT) {
            throw ApiException.badRequest("演示数据量必须在 10,000 到 20,000,000 之间");
        }
        if (!seeding.compareAndSet(false, true)) return status();
        requestedCount = count;
        indexedCount = 0;
        seedStatus = "running";
        seedError = "";
        startedAt = Instant.now();
        finishedAt = null;
        Thread.startVirtualThread(() -> seed(count));
        Map<String, Object> result = status();
        result.put("message", "深分页索引正在后台生成，可轮询状态接口查看进度");
        return result;
    }

    public Map<String, Object> status() {
        long count = 0;
        boolean available = false;
        try {
            count = elasticsearch.count(properties.getDeepIndexName());
            available = true;
        } catch (RuntimeException exception) {
            // The index may not exist before the first seed operation.
        }
        Map<String, Object> result = new LinkedHashMap<>();
        String effectiveStatus = seedStatus;
        long effectiveIndexed = indexedCount;
        long effectiveRequested = requestedCount;
        // Two Tomcat nodes share the index but keep in-memory progress separately.
        if ("idle".equals(effectiveStatus) && count >= 10_000_000) {
            effectiveStatus = "completed";
            effectiveIndexed = count;
            effectiveRequested = count;
        }
        result.put("status", effectiveStatus);
        result.put("index", properties.getDeepIndexName());
        result.put("indexed", effectiveIndexed);
        result.put("requested", effectiveRequested);
        result.put("index_count", count);
        result.put("available", available);
        result.put("error", seedError);
        result.put("started_at", startedAt == null ? null : startedAt.toString());
        result.put("finished_at", finishedAt == null ? null : finishedAt.toString());
        result.put("elapsed_seconds", startedAt == null ? 0
                : Duration.between(startedAt, finishedAt == null ? Instant.now() : finishedAt).toSeconds());
        return result;
    }

    public Map<String, Object> page(AccountPrincipal actor, long afterRank, String query, int requestedSize) {
        requireManager(actor);
        if (afterRank < 0) throw ApiException.badRequest("游标不能小于 0");
        int size = Math.max(1, Math.min(requestedSize, 20));
        ObjectNode request = mapper.createObjectNode();
        request.put("size", size);
        request.put("track_total_hits", false);
        request.putArray("_source").add("rank").add("title").add("content").add("category");
        ObjectNode queryNode = request.putObject("query");
        if (query == null || query.isBlank()) {
            queryNode.putObject("match_all");
        } else {
            ObjectNode multi = queryNode.putObject("bool").putArray("must")
                    .addObject().putObject("multi_match");
            multi.put("query", query.strip());
            multi.putArray("fields").add("title^3").add("content");
        }
        //from+size会处理大量前置记录。search_after则携带上一页最后一条排序值，从它后面继续读取
        ArrayNode sort = request.putArray("sort");
        sort.addObject().put("rank", "asc");
        request.putArray("search_after").add(afterRank);

        JsonNode response = elasticsearch.searchDeep(request);
        List<Map<String, Object>> hits = new ArrayList<>();
        long nextCursor = afterRank;
        for (JsonNode hit : response.path("hits").path("hits")) {
            JsonNode source = hit.path("_source");
            Map<String, Object> item = new LinkedHashMap<>();
            long rank = source.path("rank").asLong();
            item.put("rank", rank);
            item.put("position", rank);
            item.put("title", source.path("title").asText());
            item.put("content", source.path("content").asText());
            item.put("category", source.path("category").asText());
            hits.add(item);
            nextCursor = rank;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("after", afterRank);
        result.put("size", size);
        result.put("returned", hits.size());
        result.put("first_rank", hits.isEmpty() ? null : hits.get(0).get("rank"));
        result.put("last_rank", hits.isEmpty() ? null : hits.get(hits.size() - 1).get("rank"));
        result.put("next_cursor", nextCursor);
        result.put("pagination", "search_after");
        result.put("uses_from_size_offset", false);
        result.put("took_ms", response.path("took").asLong());
        result.put("hits", hits);
        return result;
    }
    //一千万跳的数据是怎么生成的
    private void seed(int count) {
        try {
            elasticsearch.recreateDeepIndex();
            for (int start = 1; start <= count; start += SEED_BATCH_SIZE) {
                int end = Math.min(count, start + SEED_BATCH_SIZE - 1);
                StringBuilder body = new StringBuilder(SEED_BATCH_SIZE * 220);
                for (int rank = start; rank <= end; rank++) {
                    String topic = TOPICS[(rank - 1) % TOPICS.length];
                    ObjectNode document = mapper.createObjectNode();
                    document.put("rank", rank);
                    document.put("title", topic + "搜索样本第 " + rank + " 条");
                    document.put("content", "这是用于验证 Elasticsearch 千万级深分页的模拟活动记录，"
                            + "主题为" + topic + "，序号 " + rank + "。");
                    document.put("category", topic);
                    ObjectNode envelope = mapper.createObjectNode();
                    envelope.putObject("index").put("_id", "deep-" + rank);
                    try {
                        body.append(mapper.writeValueAsString(envelope))
                                .append('\n').append(mapper.writeValueAsString(document)).append('\n');
                    } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
                        throw new IllegalStateException("无法生成深分页批量写入数据", exception);
                    }
                }
                elasticsearch.bulkDeep(body.toString(), false);
                indexedCount = end;
            }
            elasticsearch.refresh(properties.getDeepIndexName());
            seedStatus = "completed";
            finishedAt = Instant.now();
        } catch (RuntimeException exception) {
            seedStatus = "failed";
            seedError = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            finishedAt = Instant.now();
            log.warn("Deep pagination seed failed: {}", seedError);
        } finally {
            seeding.set(false);
        }
    }

    private void requireManager(AccountPrincipal actor) {
        if (!actor.isManager()) throw ApiException.forbidden("只有管理者可以使用搜索索引管理功能");
    }
}
