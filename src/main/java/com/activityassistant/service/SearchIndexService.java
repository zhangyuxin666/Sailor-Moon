package com.activityassistant.service;

import com.activityassistant.config.SearchProperties;
import com.activityassistant.integration.AiClient;
import com.activityassistant.integration.ElasticsearchClient;
import com.activityassistant.mapper.SearchIndexMapper;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds Elasticsearch documents from the PostgreSQL business data. */
@Service
public class SearchIndexService {
    private static final Logger log = LoggerFactory.getLogger(SearchIndexService.class);
    private static final int EMBEDDING_DIMENSIONS = 1536;

    private final SearchIndexMapper rows;
    private final ElasticsearchClient elasticsearch;
    private final AiClient ai;
    private final ObjectMapper mapper;
    private final SearchProperties properties;

    public SearchIndexService(SearchIndexMapper rows, ElasticsearchClient elasticsearch, AiClient ai,
                              ObjectMapper mapper, SearchProperties properties) {
        this.rows = rows;
        this.elasticsearch = elasticsearch;
        this.ai = ai;
        this.mapper = mapper;
        this.properties = properties;
    }

    public Map<String, Object> reindexAll() {
        requireEnabled();
        elasticsearch.recreateIndex();
        IndexStats stats = new IndexStats();
        indexKnowledgeRows(rows.listKnowledgeRows(null), stats);
        indexActivityRows(rows.listActivityRows(null), stats);
        elasticsearch.refresh(properties.getIndexName());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("index", properties.getIndexName());
        result.put("knowledge_documents", stats.knowledgeDocuments);
        result.put("activity_documents", stats.activityDocuments);
        result.put("indexed_chunks", stats.indexedDocuments);
        result.put("embedding_failures", stats.embeddingFailures);
        result.put("sync_mode", properties.getSyncMode());
        return result;
    }

    public void syncKnowledge(String documentId) {
        requireEnabled();
        elasticsearch.deleteByParent("knowledge:" + documentId);
        IndexStats stats = new IndexStats();
        List<Map<String, Object>> knowledge = rows.listKnowledgeRows(documentId);
        indexKnowledgeRows(knowledge, stats);
        elasticsearch.refresh(properties.getIndexName());
    }

    public void deleteKnowledge(String documentId) {
        requireEnabled();
        elasticsearch.deleteByParent("knowledge:" + documentId);
    }

    public void syncActivity(String activityId) {
        requireEnabled();
        String documentId = "activity:" + activityId;
        List<Map<String, Object>> activities = rows.listActivityRows(activityId);
        if (activities.isEmpty()) {
            elasticsearch.delete(documentId);
            return;
        }
        elasticsearch.bulk(toBulk(activities.stream().map(this::activityDocument).toList()), true);
    }

    public void deleteActivity(String activityId) {
        requireEnabled();
        elasticsearch.delete("activity:" + activityId);
    }

    private void indexKnowledgeRows(List<Map<String, Object>> knowledge, IndexStats stats) {
        List<ObjectNode> documents = new ArrayList<>();
        stats.knowledgeDocuments = knowledge.stream()
                .map(row -> String.valueOf(row.get("parent_id"))).distinct().count();
        for (Map<String, Object> row : knowledge) {
            ObjectNode document = knowledgeDocument(row, stats);
            if (document != null) documents.add(document);
        }
        flush(documents, stats);
    }

    private void indexActivityRows(List<Map<String, Object>> activities, IndexStats stats) {
        List<ObjectNode> documents = new ArrayList<>();
        stats.activityDocuments = activities.size();
        for (Map<String, Object> row : activities) {
            ObjectNode document = activityDocument(row);
            if (document != null) documents.add(document);
        }
        flush(documents, stats);
    }

    private ObjectNode knowledgeDocument(Map<String, Object> row, IndexStats stats) {
        String documentId = text(row.get("parent_id"));
        String recordId = text(row.get("record_id"));
        String organizationId = text(row.get("organization_id"));
        String content = text(row.get("content"));
        if (documentId.isBlank() || recordId.isBlank() || content.isBlank()) return null;

        int chunkIndex = number(row.get("chunk_index"), -1);
        ObjectNode document = baseDocument(
                "knowledge:" + documentId,
                "knowledge:" + recordId,
                firstNonBlank(text(row.get("source")), "知识资料"),
                content,
                "knowledge",
                documentId,
                organizationId,
                "",
                number(row.get("version"), 1),
                chunkIndex);
        document.put("title", knowledgeTitle(text(row.get("source")), chunkIndex));
        ArrayNode vector = embeddingVector(text(row.get("embedding")));
        if (vector == null) {
            vector = embed(document.path("title").asText() + "\n" + content);
            if (vector == null) stats.embeddingFailures++;
        }
        if (vector != null) document.set("semantic_vector", vector);
        return document;
    }

    private ObjectNode activityDocument(Map<String, Object> row) {
        String activityId = text(row.get("id"));
        String organizationId = text(row.get("organization_id"));
        if (activityId.isBlank()) return null;
        String title = firstNonBlank(text(row.get("title")), "未命名活动");
        String rawInput = text(row.get("raw_input"));
        String planJson = text(row.get("plan_json"));
        String content = String.join("\n", rawInput, planJson).trim();
        ObjectNode document = baseDocument(
                "activity:" + activityId,
                "activity:" + activityId,
                title,
                content,
                "activity",
                activityId,
                organizationId,
                text(row.get("user_id")),
                number(row.get("version"), 1),
                -1);
        ArrayNode vector = embed(title + "\n" + content);
        if (vector != null) document.set("semantic_vector", vector);
        return document;
    }

    private ObjectNode baseDocument(String documentId, String parentId, String title, String content,
                                    String type, String recordId, String organizationId, String ownerId,
                                    int version, int chunkIndex) {
        ObjectNode document = mapper.createObjectNode();
        document.put("id", documentId);
        document.put("record_id", recordId);
        document.put("title", title);
        document.put("source", "activity".equals(type) ? "活动" : title);
        document.put("content", content);
        document.put("type", type);
        document.put("parent_id", parentId);
        document.put("organization_id", organizationId);
        document.put("owner_id", ownerId);
        document.put("chunk_index", chunkIndex);
        document.put("version", version);
        document.put("updated_at", Instant.now().toString());
        ArrayNode scopes = document.putArray("access_scope");
        scopes.add(organizationId.isBlank() ? "public" : organizationId);
        return document;
    }

    private String knowledgeTitle(String source, int chunkIndex) {
        String base = firstNonBlank(source, "知识资料");
        return chunkIndex < 0 ? base : base + " · 第 " + (chunkIndex + 1) + " 段";
    }

    private ArrayNode embeddingVector(String text) {
        if (text == null || text.isBlank() || "null".equals(text)) return null;
        String normalized = text.trim();
        if (normalized.startsWith("[")) normalized = normalized.substring(1);
        if (normalized.endsWith("]")) normalized = normalized.substring(0, normalized.length() - 1);
        String[] values = normalized.split(",");
        if (values.length != EMBEDDING_DIMENSIONS) return null;
        ArrayNode vector = mapper.createArrayNode();
        try {
            for (String value : values) vector.add(Double.parseDouble(value.trim()));
            return vector;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private ArrayNode embed(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            List<Double> values = ai.embedding(text.length() > 100_000 ? text.substring(0, 100_000) : text);
            if (values.size() != EMBEDDING_DIMENSIONS) return null;
            ArrayNode vector = mapper.createArrayNode();
            values.forEach(vector::add);
            return vector;
        } catch (RuntimeException exception) {
            log.warn("Embedding generation failed while indexing search content: {}", exception.getMessage());
            return null;
        }
    }
    //多个文档会整理成 Elasticsearch Bulk 请求，批量写入 ES，而不是一次只写一条。
    private String toBulk(List<ObjectNode> documents) {
        StringBuilder body = new StringBuilder(documents.size() * 768);
        for (ObjectNode document : documents) {
            ObjectNode action = mapper.createObjectNode();
            ObjectNode metadata = action.putObject("index");
            metadata.put("_id", document.path("id").asText());
            try {
                body.append(mapper.writeValueAsString(action)).append('\n')
                        .append(mapper.writeValueAsString(document)).append('\n');
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("无法生成 Elasticsearch 批量写入请求", exception);
            }
        }
        return body.toString();
    }

    private void flush(List<ObjectNode> documents, IndexStats stats) {
        int batchSize = Math.max(1, Math.min(500, properties.getSyncBatchSize()));
        for (int offset = 0; offset < documents.size(); offset += batchSize) {
            int end = Math.min(documents.size(), offset + batchSize);
            List<ObjectNode> batch = documents.subList(offset, end);
            try {
                elasticsearch.bulk(toBulk(batch), false);
            } catch (RuntimeException exception) {
                ObjectNode first = batch.get(0);
                throw new IllegalStateException(exception.getMessage()
                        + "；id=" + first.path("id").asText()
                        + "，title=" + first.path("title")
                        + "，vector=" + first.path("semantic_vector").size(),
                        exception);
            }
            stats.indexedDocuments += batch.size();
        }
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Elasticsearch 搜索功能未启用");
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int number(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? second : first;
    }

    private static final class IndexStats {
        private long knowledgeDocuments;
        private long activityDocuments;
        private long indexedDocuments;
        private long embeddingFailures;
    }
}
