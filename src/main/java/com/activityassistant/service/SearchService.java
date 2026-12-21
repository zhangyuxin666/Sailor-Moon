package com.activityassistant.service;

import com.activityassistant.config.SearchProperties;
import com.activityassistant.integration.AiClient;
import com.activityassistant.integration.ElasticsearchClient;
import com.activityassistant.mapper.SearchIndexMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Browser-facing search API over Elasticsearch. */
@Service
public class SearchService {
    private static final String MARK_START = "[[[SEARCH_MARK_START]]]";
    private static final String MARK_END = "[[[SEARCH_MARK_END]]]";
    private static final Map<String, String> COMMON_CORRECTIONS = Map.ofEntries(
            Map.entry("志原者", "志愿者"),
            Map.entry("志愿着", "志愿者"),
            Map.entry("活东", "活动"),
            Map.entry("按全", "安全"),
            Map.entry("签道", "签到"),
            Map.entry("报明", "报名"),
            Map.entry("团见", "团建"),
            Map.entry("讲坐", "讲座")
    );

    private final ElasticsearchClient elasticsearch;
    private final AiClient ai;
    private final AuthService auth;
    private final SearchIndexMapper accessRows;
    private final ObjectMapper mapper;
    private final SearchProperties properties;

    public SearchService(ElasticsearchClient elasticsearch, AiClient ai, AuthService auth,
                         SearchIndexMapper accessRows, ObjectMapper mapper, SearchProperties properties) {
        this.elasticsearch = elasticsearch;
        this.ai = ai;
        this.auth = auth;
        this.accessRows = accessRows;
        this.mapper = mapper;
        this.properties = properties;
    }
    //Service 判断搜索模式
    public Map<String, Object> search(AccountPrincipal actor, String query, String mode, int requestedSize) {
        String normalized = normalizeQuery(query);
        String organizationId = organization(actor);
        ArrayNode accessScopes = scopes(actor, organizationId);
        int size = Math.max(1, Math.min(requestedSize, 20));
        if ("semantic".equalsIgnoreCase(mode)) {
            try {
                return semanticSearch(normalized, size, accessScopes, actor);
            } catch (ApiException exception) {
                Map<String, Object> fallback = fullTextSearch(normalized, size, accessScopes, actor);
                fallback.put("requested_mode", "semantic");
                fallback.put("mode", "fulltext");
                fallback.put("fallback_reason", "语义向量服务暂时不可用，已回退全文搜索");
                return fallback;
            }
        }
        return fullTextSearch(normalized, size, accessScopes, actor);
    }
    //联想
    public Map<String, Object> suggest(AccountPrincipal actor, String query, int requestedSize) {
        String normalized = normalizeQuery(query);
        String organizationId = organization(actor);
        ArrayNode accessScopes = scopes(actor, organizationId);
        int size = Math.max(1, Math.min(requestedSize, 10));
        ObjectNode body = mapper.createObjectNode();
        body.put("size", size);
        body.put("track_total_hits", false);
        ArrayNode source = body.putArray("_source");
        source.add("title");
        source.add("source");
        source.add("type");
        source.add("parent_id");
        //查询条件
        ObjectNode bool = body.putObject("query").putObject("bool");
        ObjectNode multiMatch = bool.putArray("must").addObject().putObject("multi_match");
        multiMatch.put("query", normalized);
        multiMatch.put("type", "bool_prefix");
        multiMatch.putArray("fields").add("title.suggest").add("title.suggest._2gram")
                .add("title.suggest._3gram").add("source.suggest");
        bool.putArray("filter").addObject().putObject("terms")
                .set("access_scope", accessScopes);
        //七、后端如何整理返回结果
        //SearchService.suggest() 会遍历 ES 返回的 hits.hits：
        List<Map<String, Object>> suggestions = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode hit : elasticsearch.search(body).path("hits").path("hits")) {
            String label = hit.path("_source").path("title").asText();
            if (label.isBlank() || !seen.add(label)) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("text", label);
            item.put("source", hit.path("_source").path("source").asText());
            item.put("type", hit.path("_source").path("type").asText());
            item.put("parent_id", hit.path("_source").path("parent_id").asText());
            suggestions.add(item);
        }
        return Map.of("query", normalized, "suggestions", suggestions);
    }

    //全文查询 Elasticsearch
    private Map<String, Object> fullTextSearch(String query, int size, ArrayNode accessScopes,
                                               AccountPrincipal actor) {
        JsonNode response = searchBody(query, size, false, false, accessScopes);
        String corrected = applyKnownCorrections(query);
        boolean fuzzy = false;
        if (total(response) == 0 && !corrected.equals(query)) {
            JsonNode correctedResponse = searchBody(corrected, size, false, false, accessScopes);
            if (total(correctedResponse) > 0) {
                response = correctedResponse;
            } else {
                response = searchBody(query, size, true, true, accessScopes);
                fuzzy = true;
            }
        } else if (total(response) == 0) {
            response = searchBody(query, size, true, true, accessScopes);
            fuzzy = true;
        }

        Set<String> suggestions = parseSuggestions(response);
        String correctedQuery = corrected;
        if (fuzzy) {
            String suggested = correctedQuery(query, response);
            if (!suggested.equals(query)) correctedQuery = suggested;
            for (JsonNode hit : response.path("hits").path("hits")) {
                String candidate = hit.path("_source").path("title").asText();
                if (!candidate.isBlank() && !candidate.equals(query)) {
                    suggestions.add(candidate);
                    break;
                }
            }
            if (correctedQuery.equals(query) && !suggestions.isEmpty()) {
                correctedQuery = suggestions.iterator().next();
            }
        }

        Map<String, Object> result = responseMetadata(response, query, "fulltext");
        result.put("suggestions", suggestions);
        result.put("corrected_query", correctedQuery);
        result.put("used_fuzzy", fuzzy);
        result.put("results", parseHits(response, actor));
        return result;
    }

    private JsonNode searchBody(String query, int size, boolean fuzzy, boolean withSuggestions,
                                ArrayNode accessScopes) {
        ObjectNode body = mapper.createObjectNode();
        body.put("size", size);
        body.put("track_total_hits", true);
        body.putArray("_source").add("title").add("source").add("content").add("type")
                .add("parent_id").add("chunk_index").add("organization_id").add("version");
        ObjectNode bool = body.putObject("query").putObject("bool");
        ObjectNode multiMatch = bool.putArray("must").addObject().putObject("multi_match");
        multiMatch.put("query", query);
        multiMatch.putArray("fields").add("title^5").add("title.suggest^2")
                .add("source^2.5").add("content");
        multiMatch.put("type", "best_fields");
        if (fuzzy) {
            //错别字模糊匹配，fuzzy
            multiMatch.put("fuzziness", "AUTO");
            multiMatch.put("prefix_length", 1);
            multiMatch.put("max_expansions", 30);
        }
        multiMatch.put("minimum_should_match", "70%");
        bool.putArray("filter").addObject().putObject("terms")
                .set("access_scope", accessScopes);
    //高亮
        ObjectNode highlight = body.putObject("highlight");
        highlight.putArray("pre_tags").add(MARK_START);
        highlight.putArray("post_tags").add(MARK_END);
        ObjectNode fields = highlight.putObject("fields");
        fields.putObject("title").put("number_of_fragments", 0);
        fields.putObject("source").put("number_of_fragments", 0);
        fields.putObject("content").put("fragment_size", 160).put("number_of_fragments", 1);

        if (withSuggestions) {
            ObjectNode spelling = body.putObject("suggest").putObject("spelling");
            spelling.put("text", query);
            ObjectNode term = spelling.putObject("term");
            term.put("field", "title");
            term.put("suggest_mode", "always");
            term.put("size", 5);
            term.put("string_distance", "damerau_levenshtein");
        }
        return elasticsearch.search(body);
    }

    private Map<String, Object> semanticSearch(String query, int size, ArrayNode accessScopes,
                                               AccountPrincipal actor) {
        List<Double> embedding = ai.embedding(query);
        if (embedding.size() != 1536) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "语义向量维度不是 1536，无法执行 kNN 搜索");
        }
        ObjectNode body = mapper.createObjectNode();
        body.put("size", size);
        body.put("track_total_hits", true);
        body.putArray("_source").add("title").add("source").add("content").add("type")
                .add("parent_id").add("chunk_index").add("organization_id").add("version");
        //语义KNN，以及余弦相似
        ObjectNode knn = body.putObject("knn");
        knn.put("field", "semantic_vector");
        ArrayNode vector = knn.putArray("query_vector");
        embedding.forEach(vector::add);
        knn.put("k", Math.max(10, size * 4));
        knn.put("num_candidates", Math.max(100, size * 20));
        ObjectNode filter = knn.putObject("filter");
        filter.set("terms", mapper.createObjectNode().set("access_scope", accessScopes));

        JsonNode response = elasticsearch.search(body);
        Map<String, Object> result = responseMetadata(response, query, "semantic");
        result.put("suggestions", List.of());
        result.put("corrected_query", query);
        result.put("used_fuzzy", false);
        result.put("results", parseHits(response, actor));
        return result;
    }

    private List<Map<String, Object>> parseHits(JsonNode response, AccountPrincipal actor) {
        List<Map<String, Object>> results = new ArrayList<>();
        for (JsonNode hit : response.path("hits").path("hits")) {
            JsonNode source = hit.path("_source");
            String type = source.path("type").asText();
            String documentId = hit.path("_id").asText();
            String parentId = source.path("parent_id").asText();
            String title = highlighted(hit, "title", source.path("title").asText());
            String content = highlighted(hit, "content",
                    excerpt(source.path("content").asText(), 220));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", documentId);
            item.put("type", type);
            item.put("parent_id", parentId);
            item.put("title_html", title);
            item.put("snippet_html", content);
            item.put("source", source.path("source").asText());
            item.put("chunk_index", source.path("chunk_index").asInt(-1));
            item.put("score", hit.path("_score").asDouble(0));
            item.put("route", routeFor(type, documentId, parentId, actor));
            results.add(item);
        }
        return results;
    }

    private String routeFor(String type, String documentId, String parentId, AccountPrincipal actor) {
        if (actor == null) return "/login";
        boolean manager = actor.isManager();
        String resourceId = resourceId(documentId);
        String parentResourceId = resourceId(parentId);
        return switch (type) {
            case "activity" -> manager
                    ? "/activity/" + resourceId
                    : "/discover?activity=" + resourceId;
            case "class" -> manager
                    ? "/members?class=" + resourceId
                    : "/chat?class=" + resourceId;
            case "task" -> manager
                    ? "/activity/" + parentResourceId
                    : "/my-tasks?tab=activities&activity=" + parentResourceId;
            case "todo" -> manager
                    ? "/assignments?todo=" + resourceId
                    : "/my-tasks?tab=assignments&todo=" + resourceId;
            case "template" -> "/templates?template=" + resourceId;
            case "knowledge" -> "/knowledge?document=" + resourceId;
            default -> "/search";
        };
    }

    private String resourceId(String value) {
        int separator = value == null ? -1 : value.indexOf(':');
        return separator >= 0 ? value.substring(separator + 1) : (value == null ? "" : value);
    }

    private Map<String, Object> responseMetadata(JsonNode response, String query, String mode) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("query", query);
        result.put("mode", mode);
        result.put("took_ms", response.path("took").asLong());
        JsonNode total = response.path("hits").path("total");
        long hitCount = response.path("hits").path("hits").size();
        result.put("total", total.isObject() ? total.path("value").asLong(hitCount) : total.asLong(hitCount));
        result.put("total_relation", total.isObject() ? total.path("relation").asText("eq") : "eq");
        return result;
    }

    private Set<String> parseSuggestions(JsonNode response) {
        Set<String> suggestions = new LinkedHashSet<>();
        response.path("suggest").forEach(group -> {
            JsonNode options = group.path("options");
            if (!options.isArray()) return;
            for (JsonNode option : options) {
                String text = option.path("text").asText();
                if (!text.isBlank()) suggestions.add(text);
            }
        });
        return suggestions;
    }

    private String correctedQuery(String query, JsonNode response) {
        String corrected = query;
        JsonNode groups = response.path("suggest");
        if (!groups.isObject()) return corrected;
        var groupFields = groups.fields();
        while (groupFields.hasNext()) {
            JsonNode options = groupFields.next().getValue().path("options");
            if (!options.isArray()) continue;
            for (JsonNode option : options) {
                String original = option.path("term").asText();
                String suggestion = option.path("text").asText();
                if (!original.isBlank() && !suggestion.isBlank()) corrected = corrected.replace(original, suggestion);
            }
        }
        return corrected;
    }

    private String applyKnownCorrections(String query) {
        String corrected = query;
        for (Map.Entry<String, String> entry : COMMON_CORRECTIONS.entrySet()) {
            corrected = corrected.replace(entry.getKey(), entry.getValue());
        }
        return corrected;
    }

    private long total(JsonNode response) {
        JsonNode total = response.path("hits").path("total");
        return total.isObject() ? total.path("value").asLong() : total.asLong();
    }

    //四、后端为什么要先转义高亮片段再替换特殊标记
    // Elasticsearch 找到关键词后，不直接返回 <mark>关键词</mark>，
    // 而是先返回带特殊标记的高亮片段。后端先对整段文本做 HTML 转义，防止 XSS，再把特殊标记替换成 <mark>
    private String highlighted(JsonNode hit, String field, String fallback) {
        JsonNode fragments = hit.path("highlight").path(field);
        String fragment = fragments.isArray() && !fragments.isEmpty() ? fragments.get(0).asText() : fallback;
        String escaped = HtmlUtils.htmlEscape(fragment);
        return escaped.replace(MARK_START, "<mark>").replace(MARK_END, "</mark>");
    }

    private String excerpt(String value, int maxLength) {
        String normalized = value == null ? "" : value.replaceAll("\\s+", " ").trim();
        return normalized.length() <= maxLength ? normalized : normalized.substring(0, maxLength) + "…";
    }

    private ArrayNode scopes(AccountPrincipal actor, String organizationId) {
        ArrayNode scopes = mapper.createArrayNode();
        scopes.add("public");
        if (actor == null) return scopes;
        scopes.add("user:" + actor.id());
        if (actor.isManager()) {
            scopes.add("manager");
            if (organizationId != null && !organizationId.isBlank()) {
                scopes.add("manager:" + organizationId);
            }
        } else {
            for (String classId : accessRows.listMemberClassIds(actor.id())) {
                if (classId != null && !classId.isBlank()) scopes.add("class:" + classId);
            }
        }
        return scopes;
    }

    private String normalizeQuery(String query) {
        if (query == null || query.isBlank()) throw ApiException.badRequest("请输入搜索内容");
        String normalized = query.strip();
        if (normalized.length() > 300) throw ApiException.badRequest("搜索内容不能超过 300 个字符");
        return normalized;
    }

    private String organization(AccountPrincipal actor) {
        if (actor == null) return null;
        String organizationId = auth.organizationOf(actor.id());
        return organizationId == null || organizationId.isBlank() ? null : organizationId;
    }
}
