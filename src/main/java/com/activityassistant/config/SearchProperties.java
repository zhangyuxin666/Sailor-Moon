package com.activityassistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Elasticsearch search and synchronization settings. */
@Component
@ConfigurationProperties(prefix = "app.search")
public class SearchProperties {
    private boolean enabled = true;
    private String elasticsearchUrl = "http://127.0.0.1:9200";
    private String indexName = "activity-search-v1";
    private String deepIndexName = "activity-search-deep-v1";
    private String syncMode = "dual-write";
    private int syncBatchSize = 100;
    private Duration requestTimeout = Duration.ofSeconds(15);

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getElasticsearchUrl() {
        return elasticsearchUrl;
    }

    public void setElasticsearchUrl(String elasticsearchUrl) {
        this.elasticsearchUrl = elasticsearchUrl;
    }

    public String getIndexName() {
        return indexName;
    }

    public void setIndexName(String indexName) {
        this.indexName = indexName;
    }

    public String getDeepIndexName() {
        return deepIndexName;
    }

    public void setDeepIndexName(String deepIndexName) {
        this.deepIndexName = deepIndexName;
    }

    public String getSyncMode() {
        return syncMode;
    }

    public void setSyncMode(String syncMode) {
        this.syncMode = syncMode;
    }

    public int getSyncBatchSize() {
        return syncBatchSize;
    }

    public void setSyncBatchSize(int syncBatchSize) {
        this.syncBatchSize = syncBatchSize;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public boolean dualWriteEnabled() {
        return enabled && "dual-write".equalsIgnoreCase(syncMode);
    }
}
