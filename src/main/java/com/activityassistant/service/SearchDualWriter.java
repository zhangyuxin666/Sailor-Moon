package com.activityassistant.service;

import com.activityassistant.config.SearchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Application-level dual write. The database remains authoritative. */
@Service
public class SearchDualWriter {
    private static final Logger log = LoggerFactory.getLogger(SearchDualWriter.class);
    private final SearchIndexService index;
    private final SearchProperties properties;

    public SearchDualWriter(SearchIndexService index, SearchProperties properties) {
        this.index = index;
        this.properties = properties;
    }

    public void knowledgeAfterCommit(String documentId) {
        afterCommit(() -> index.syncKnowledge(documentId));
    }

    public void activityAfterCommit(String activityId) {
        afterCommit(() -> index.syncActivity(activityId));
    }

    private void afterCommit(Runnable action) {
        if (!properties.dualWriteEnabled()) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runSafely(action);
                }
            });
        } else {
            runSafely(action);
        }
    }

    private void runSafely(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException exception) {
            // The durable outbox relay retries the same aggregate if this direct write fails.
            log.warn("Direct Elasticsearch dual write failed; the outbox will retry: {}", exception.getMessage());
        }
    }
}
