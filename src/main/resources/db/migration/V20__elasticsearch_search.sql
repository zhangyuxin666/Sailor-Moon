-- Durable search synchronization queue.
-- Application dual-write provides low latency; this outbox supports retry and
-- the CDC-style path used when SEARCH_SYNC_MODE=canal.
CREATE TABLE IF NOT EXISTS search_sync_outbox (
    id BIGSERIAL PRIMARY KEY,
    aggregate_type VARCHAR(32) NOT NULL CHECK (aggregate_type IN ('activity','knowledge')),
    aggregate_id VARCHAR(80) NOT NULL,
    operation VARCHAR(16) NOT NULL CHECK (operation IN ('INSERT','UPDATE','DELETE')),
    status VARCHAR(16) NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending','processing','done','failed')),
    attempts INTEGER NOT NULL DEFAULT 0,
    error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    available_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    processed_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS ix_search_sync_outbox_pending
    ON search_sync_outbox(status, available_at, id);

CREATE OR REPLACE FUNCTION enqueue_search_sync_event() RETURNS trigger AS $$
DECLARE
    resource_id TEXT;
BEGIN
    IF TG_TABLE_NAME = 'rag_documents' THEN
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id::text ELSE NEW.id::text END;
        INSERT INTO search_sync_outbox(aggregate_type, aggregate_id, operation)
        VALUES ('knowledge', resource_id, TG_OP);
        RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
    END IF;

    resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id::text ELSE NEW.id::text END;
    INSERT INTO search_sync_outbox(aggregate_type, aggregate_id, operation)
    VALUES ('activity', resource_id, TG_OP);
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_search_sync_activities ON activities;
CREATE TRIGGER trg_search_sync_activities
    AFTER INSERT OR UPDATE OR DELETE ON activities
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();

DROP TRIGGER IF EXISTS trg_search_sync_rag_documents ON rag_documents;
CREATE TRIGGER trg_search_sync_rag_documents
    AFTER INSERT OR UPDATE OR DELETE ON rag_documents
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();
