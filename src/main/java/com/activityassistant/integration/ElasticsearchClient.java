package com.activityassistant.integration;

import com.activityassistant.config.SearchProperties;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Thin Elasticsearch REST adapter used by search and indexing services. */
@Component
public class ElasticsearchClient {
    private final RestClient client;
    private final ObjectMapper mapper;
    private final SearchProperties properties;

    public ElasticsearchClient(RestClient.Builder builder, ObjectMapper mapper, SearchProperties properties) {
        this.client = builder.baseUrl(properties.getElasticsearchUrl())
                .configureMessageConverters(converters ->
                        converters.withJsonConverter(new MappingJackson2HttpMessageConverter(mapper)))
                .build();
        this.mapper = mapper;
        this.properties = properties;
    }

    public void ensureIndex() {
        ensureIndex(properties.getIndexName(), "elasticsearch/activity-search-index.json");
    }
    public void ensureDeepIndex() {
        ensureIndex(properties.getDeepIndexName(), "elasticsearch/deep-search-index.json");
    }

    private void ensureIndex(String index, String mappingResource) {
        requireEnabled();
        try {
            Boolean exists = client.head().uri("/{index}", index)
                    .exchange((request, response) -> response.getStatusCode().is2xxSuccessful());
            if (Boolean.TRUE.equals(exists)) return;
            String mapping = new ClassPathResource(mappingResource).getContentAsString(StandardCharsets.UTF_8);
            request(HttpMethod.PUT, "/" + index, mapping, MediaType.APPLICATION_JSON);
        } catch (IOException exception) {
            throw new IllegalStateException("无法读取 Elasticsearch 索引映射", exception);
        } catch (RestClientException exception) {
            throw unavailable(exception);
        }
    }

    public boolean available() {
        if (!properties.isEnabled()) return false;
        try {
            JsonNode health = request(HttpMethod.GET, "/_cluster/health?wait_for_status=yellow&timeout=2s", null,
                    MediaType.APPLICATION_JSON);
            String status = health.path("status").asText();
            return "green".equals(status) || "yellow".equals(status);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    public JsonNode search(JsonNode body) {
        ensureIndex();
        return request(HttpMethod.POST, "/" + properties.getIndexName() + "/_search", body,
                MediaType.APPLICATION_JSON);
    }

    public JsonNode searchDeep(JsonNode body) {
        ensureDeepIndex();
        return request(HttpMethod.POST, "/" + properties.getDeepIndexName() + "/_search", body,
                MediaType.APPLICATION_JSON);
    }

    public void bulk(String ndjson, boolean refresh) {
        ensureIndex();
        JsonNode result = request(HttpMethod.POST,
                "/" + properties.getIndexName() + "/_bulk?refresh=" + refresh,
                ndjson.getBytes(StandardCharsets.UTF_8),
                MediaType.parseMediaType("application/x-ndjson"));
        if (result.path("errors").asBoolean(false)) {
            throw new IllegalStateException("Elasticsearch 搜索文档批量写入失败：" + firstBulkError(result));
        }
    }

    public void bulkDeep(String ndjson, boolean refresh) {
        ensureDeepIndex();
        JsonNode result = request(HttpMethod.POST,
                "/" + properties.getDeepIndexName() + "/_bulk?refresh=" + refresh,
                ndjson.getBytes(StandardCharsets.UTF_8), MediaType.parseMediaType("application/x-ndjson"));
        if (result.path("errors").asBoolean(false)) {
            throw new IllegalStateException("Elasticsearch 深分页数据批量写入失败：" + firstBulkError(result));
        }
    }

    public void deleteByParent(String parentId) {
        ensureIndex();
        request(HttpMethod.POST, "/" + properties.getIndexName() + "/_delete_by_query?conflicts=proceed&refresh=true",
                Map.of("query", Map.of("term", Map.of("parent_id", parentId))), MediaType.APPLICATION_JSON);
    }

    public void delete(String documentId) {
        ensureIndex();
        try {
            client.delete().uri("/{index}/_doc/{id}?refresh=true", properties.getIndexName(), documentId)
                    .retrieve().toBodilessEntity();
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() != 404) throw unavailable(exception);
        } catch (RestClientException exception) {
            throw unavailable(exception);
        }
    }

    public void recreateDeepIndex() {
        requireEnabled();
        deleteIndex(properties.getDeepIndexName());
        ensureDeepIndex();
    }

    public void recreateIndex() {
        requireEnabled();
        deleteIndex(properties.getIndexName());
        ensureIndex();
    }

    private void deleteIndex(String index) {
        try {
            client.delete().uri("/{index}", index).retrieve().toBodilessEntity();
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() != 404) throw unavailable(exception);
        } catch (RestClientException exception) {
            throw unavailable(exception);
        }
    }

    public void refresh(String index) {
        request(HttpMethod.POST, "/" + index + "/_refresh", null, MediaType.APPLICATION_JSON);
    }

    public long count(String index) {
        JsonNode result = request(HttpMethod.GET, "/" + index + "/_count", null, MediaType.APPLICATION_JSON);
        return result.path("count").asLong();
    }

    public boolean documentExists(String index, String id) {
        try {
            Boolean exists = client.head().uri("/{index}/_doc/{id}", index, id)
                    .exchange((request, response) -> response.getStatusCode().is2xxSuccessful());
            return Boolean.TRUE.equals(exists);
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) return false;
            throw unavailable(exception);
        } catch (RestClientException exception) {
            throw unavailable(exception);
        }
    }

    public void indexDocument(String index, String id, JsonNode document) {
        request(HttpMethod.PUT, "/" + index + "/_doc/" + id + "?refresh=true",
                document, MediaType.APPLICATION_JSON);
    }

    private JsonNode request(HttpMethod method, String path, Object body, MediaType contentType) {
        requireEnabled();
        try {
            RestClient.RequestBodySpec specification = client.method(method).uri(path).contentType(contentType);
            RestClient.RequestHeadersSpec<?> request = body == null ? specification : specification.body(body);
            JsonNode response = request.retrieve().body(JsonNode.class);
            return response == null ? mapper.createObjectNode() : response;
        } catch (RestClientResponseException exception) {
            throw unavailable(exception);
        } catch (RestClientException exception) {
            throw unavailable(exception);
        }
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Elasticsearch 搜索功能未启用");
        }
    }

    private ApiException unavailable(Exception exception) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                "Elasticsearch 暂时不可用，请检查搜索服务后重试");
    }

    private String firstBulkError(JsonNode result) {
        for (JsonNode item : result.path("items")) {
            JsonNode operation = item.elements().hasNext() ? item.elements().next() : mapper.createObjectNode();
            JsonNode error = operation.path("error");
            if (!error.isMissingNode()) {
                String type = error.path("type").asText("unknown");
                String reason = error.path("reason").asText("unknown");
                return type + ": " + reason;
            }
        }
        return "unknown";
    }
}
