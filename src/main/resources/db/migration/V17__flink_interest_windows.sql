ALTER TABLE behavior_events ADD COLUMN published_to_stream_at timestamptz;
CREATE INDEX ix_behavior_events_unpublished
    ON behavior_events (occurred_at, account_id, event_id)
    WHERE published_to_stream_at IS NULL;

CREATE TABLE flink_interest_windows (
    account_id varchar(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    category varchar(20) NOT NULL,
    window_start timestamp NOT NULL,
    view_count bigint NOT NULL,
    dwell_ms bigint NOT NULL,
    share_clicks bigint NOT NULL,
    score bigint NOT NULL,
    PRIMARY KEY (account_id, category, window_start)
);
