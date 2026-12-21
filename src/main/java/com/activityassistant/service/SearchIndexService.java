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
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** Builds Elasticsearch documents from the PostgreSQL business data. */
@Service
public class SearchIndexService {
    private static final Logger log = LoggerFactory.getLogger(SearchIndexService.class);
    private static final int EMBEDDING_DIMENSIONS = 1536;
    private static final String SEARCH_SCHEMA_MARKER = "__search_schema_v2__";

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
    /*
    * 删除旧交流索引
    → 从 PostgreSQL 查询活动和知识分片
    → 转成 ES 文档
    → Bulk 批量写入
    → Refresh
    * */
    public Map<String, Object> reindexAll() {
        requireEnabled();
        elasticsearch.recreateIndex();
        IndexStats stats = new IndexStats();
        indexKnowledgeRows(rows.listKnowledgeRows(null), stats);
        indexActivityRows(rows.listActivityRows(null), stats);
        indexClassRows(rows.listClassRows(null), stats);
        indexTaskRows(rows.listTaskRows(null), stats);
        indexTodoRows(rows.listTodoRows(null), stats);
        indexTemplateRows(rows.listTemplateRows(null), stats);
        elasticsearch.indexDocument(properties.getIndexName(), SEARCH_SCHEMA_MARKER, schemaMarker());
        elasticsearch.refresh(properties.getIndexName());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("index", properties.getIndexName());
        result.put("knowledge_documents", stats.knowledgeDocuments);
        result.put("activity_documents", stats.activityDocuments);
        result.put("class_documents", stats.classDocuments);
        result.put("task_documents", stats.taskDocuments);
        result.put("todo_documents", stats.todoDocuments);
        result.put("template_documents", stats.templateDocuments);
        result.put("indexed_chunks", stats.indexedDocuments);
        result.put("embedding_failures", stats.embeddingFailures);
        result.put("sync_mode", properties.getSyncMode());
        return result;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void ensureSearchSchema() {
        if (!properties.isEnabled()) return;
        try {
            if (elasticsearch.documentExists(properties.getIndexName(), SEARCH_SCHEMA_MARKER)) return;
            if (!rows.trySearchIndexLock()) return;
            if (elasticsearch.documentExists(properties.getIndexName(), SEARCH_SCHEMA_MARKER)) return;
            Map<String, Object> result = reindexAll();
            log.info("Search index upgraded to schema v2: {}", result);
        } catch (RuntimeException exception) {
            log.warn("Search index schema upgrade failed: {}", exception.getMessage());
        }
    }
    //双写最终在哪里写入 ES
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

    public void syncClass(String classId) {
        syncSimple("class:" + classId, rows.listClassRows(classId), this::classDocument);
    }

    public void syncTask(String taskId) {
        syncSimple("task:" + taskId, rows.listTaskRows(taskId), this::taskDocument);
    }

    public void syncTodo(String todoId) {
        syncSimple("todo:" + todoId, rows.listTodoRows(todoId), this::todoDocument);
    }

    public void syncTemplate(String templateId) {
        syncSimple("template:" + templateId, rows.listTemplateRows(templateId), this::templateDocument);
    }

    private void syncSimple(String documentId, List<Map<String, Object>> rows,
                            Function<Map<String, Object>, ObjectNode> builder) {
        requireEnabled();
        List<ObjectNode> documents = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            ObjectNode document = builder.apply(row);
            if (document != null) documents.add(document);
        }
        if (documents.isEmpty()) {
            elasticsearch.delete(documentId);
            return;
        }
        elasticsearch.bulk(toBulk(documents), true);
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

    private void indexClassRows(List<Map<String, Object>> classes, IndexStats stats) {
        stats.classDocuments = classes.size();
        flush(classes.stream().map(this::classDocument).filter(Objects::nonNull).toList(), stats);
    }

    private void indexTaskRows(List<Map<String, Object>> tasks, IndexStats stats) {
        stats.taskDocuments = tasks.size();
        flush(tasks.stream().map(this::taskDocument).filter(Objects::nonNull).toList(), stats);
    }

    private void indexTodoRows(List<Map<String, Object>> todos, IndexStats stats) {
        stats.todoDocuments = todos.size();
        flush(todos.stream().map(this::todoDocument).filter(Objects::nonNull).toList(), stats);
    }

    private void indexTemplateRows(List<Map<String, Object>> templates, IndexStats stats) {
        stats.templateDocuments = templates.size();
        flush(templates.stream().map(this::templateDocument).filter(Objects::nonNull).toList(), stats);
    }

//这个方法负责把postgreSQL查询出来的一行业务数据转换成Elasticsearch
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
        setScopes(document, organizationId.isBlank()
                ? List.of("manager")
                : List.of("manager:" + organizationId));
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
        String ownerAccountId = text(row.get("owner_account_id"));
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
                firstNonBlank(ownerAccountId, text(row.get("user_id"))),
                number(row.get("version"), 1),
                -1);
        List<String> accessScopes = new ArrayList<>();
        if (organizationId.isBlank()) {
            accessScopes.add("public");
        } else {
            accessScopes.add("manager:" + organizationId);
        }
        if (!ownerAccountId.isBlank()) accessScopes.add("user:" + ownerAccountId);
        for (String classId : splitCsv(text(row.get("class_ids")))) {
            accessScopes.add("class:" + classId);
        }
        setScopes(document, accessScopes);
        ArrayNode vector = embed(title + "\n" + content);
        if (vector != null) document.set("semantic_vector", vector);
        return document;
    }

    private ObjectNode classDocument(Map<String, Object> row) {
        String classId = text(row.get("id"));
        if (classId.isBlank()) return null;
        String organizationId = text(row.get("organization_id"));
        String name = firstNonBlank(text(row.get("name")), "未命名班级");
        ObjectNode document = baseDocument(
                "class:" + classId,
                "class:" + classId,
                name,
                "班级名称：" + name,
                "class",
                classId,
                organizationId,
                text(row.get("manager_id")),
                1,
                -1);
        document.put("source", "班级");
        List<String> accessScopes = new ArrayList<>();
        if (organizationId.isBlank()) {
            accessScopes.add("public");
        } else {
            accessScopes.add("manager:" + organizationId);
        }
        accessScopes.add("class:" + classId);
        setScopes(document, accessScopes);
        return document;
    }

    private ObjectNode taskDocument(Map<String, Object> row) {
        String taskId = text(row.get("id"));
        String activityId = text(row.get("activity_id"));
        if (taskId.isBlank()) return null;
        String organizationId = text(row.get("organization_id"));
        String title = firstNonBlank(text(row.get("title")), "未命名活动任务");
        String content = joinLines(
                text(row.get("description")),
                "所属活动：" + text(row.get("activity_title")),
                "负责人：" + text(row.get("assignee")),
                "任务状态：" + text(row.get("status")),
                "优先级：" + text(row.get("priority")),
                text(row.get("deadline")).isBlank() ? "" : "截止时间：" + text(row.get("deadline"))
        );
        ObjectNode document = baseDocument(
                "task:" + taskId,
                "activity:" + activityId,
                title,
                content,
                "task",
                taskId,
                organizationId,
                text(row.get("assignee")),
                number(row.get("version"), 1),
                -1);
        document.put("source", "活动任务");
        List<String> accessScopes = managerScopes(organizationId);
        for (String accountId : splitCsv(text(row.get("assignee_ids")))) {
            accessScopes.add("user:" + accountId);
        }
        setScopes(document, accessScopes);
        return document;
    }

    private ObjectNode todoDocument(Map<String, Object> row) {
        String todoId = text(row.get("id"));
        if (todoId.isBlank()) return null;
        String classId = text(row.get("class_id"));
        String organizationId = text(row.get("organization_id"));
        String title = firstNonBlank(text(row.get("title")), "未命名班级作业");
        String content = joinLines(
                text(row.get("description")),
                "所属班级：" + text(row.get("class_name")),
                "任务类型：" + text(row.get("kind")),
                "任务状态：" + text(row.get("status")),
                text(row.get("deadline")).isBlank() ? "" : "截止时间：" + text(row.get("deadline"))
        );
        ObjectNode document = baseDocument(
                "todo:" + todoId,
                "class:" + classId,
                title,
                content,
                "todo",
                todoId,
                organizationId,
                text(row.get("creator_id")),
                1,
                -1);
        document.put("source", "班级作业");
        List<String> accessScopes = managerScopes(organizationId);
        for (String accountId : splitCsv(text(row.get("assignee_ids")))) {
            accessScopes.add("user:" + accountId);
        }
        setScopes(document, accessScopes);
        return document;
    }

    private ObjectNode templateDocument(Map<String, Object> row) {
        String templateId = text(row.get("id"));
        if (templateId.isBlank()) return null;
        String organizationId = text(row.get("organization_id"));
        String name = firstNonBlank(text(row.get("name")), "未命名模板");
        String description = text(row.get("description"));
        ObjectNode document = baseDocument(
                "template:" + templateId,
                "template:" + templateId,
                name,
                description,
                "template",
                templateId,
                organizationId,
                text(row.get("creator_id")),
                number(row.get("version"), 1),
                -1);
        document.put("source", "业务模板");
        setScopes(document, managerScopes(organizationId));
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
        return document;
    }

    private void setScopes(ObjectNode document, List<String> scopes) {
        ArrayNode values = document.putArray("access_scope");
        if (scopes.isEmpty()) {
            values.add("__none__");
            return;
        }
        for (String scope : scopes.stream().filter(Objects::nonNull).map(String::trim)
                .filter(value -> !value.isBlank()).distinct().toList()) {
            values.add(scope);
        }
        if (values.size() == 0) values.add("__none__");
    }

    private List<String> managerScopes(String organizationId) {
        List<String> scopes = new ArrayList<>();
        if (!organizationId.isBlank()) scopes.add("manager:" + organizationId);
        return scopes;
    }

    private List<String> splitCsv(String value) {
        if (value == null || value.isBlank()) return List.of();
        List<String> values = new ArrayList<>();
        for (String part : value.split(",")) {
            String item = part.trim();
            if (!item.isBlank()) values.add(item);
        }
        return values;
    }

    private String joinLines(String... values) {
        List<String> lines = new ArrayList<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) lines.add(value.trim());
        }
        return String.join("\n", lines);
    }

    private ObjectNode schemaMarker() {
        ObjectNode document = mapper.createObjectNode();
        document.put("id", SEARCH_SCHEMA_MARKER);
        document.put("record_id", SEARCH_SCHEMA_MARKER);
        document.put("title", "搜索索引版本 v2");
        document.put("source", "系统");
        document.put("content", "");
        document.put("type", "_meta");
        document.put("parent_id", SEARCH_SCHEMA_MARKER);
        document.put("organization_id", "");
        document.put("owner_id", "");
        document.put("chunk_index", -1);
        document.put("version", 2);
        document.put("updated_at", Instant.now().toString());
        setScopes(document, List.of("__internal__"));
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
        private long classDocuments;
        private long taskDocuments;
        private long todoDocuments;
        private long templateDocuments;
        private long indexedDocuments;
        private long embeddingFailures;
    }
}
