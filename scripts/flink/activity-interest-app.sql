-- 定义真实业务流的 Flink 去重、窗口聚合及 Kafka 输出。

-- Application topic and output topic are provisioned by scripts/flink/app.ps1.
SET 'table.local-time-zone' = 'UTC';
SET 'table.dml-sync' = 'false';
SET 'execution.checkpointing.interval' = '10 s';

-- 输入为后端事件，时间取数据库事件时间的毫秒值。
-- 水位线允许十秒乱序，窗口随事件时间推进结算。
CREATE TABLE activity_behavior (
    account_id STRING,
    event_id STRING,
    category STRING,
    event_type STRING,
    duration_ms INT,
    event_time_ms BIGINT,
    event_time AS TO_TIMESTAMP_LTZ(event_time_ms, 3),
    -- 按客户端上报的事件时间聚合，并用十秒水位线容纳乱序到达的事件。
    WATERMARK FOR event_time AS event_time - INTERVAL '10' SECOND
) WITH (
    'connector' = 'kafka',
    'topic' = 'activity-behavior',
    'properties.bootstrap.servers' = 'kafka:9092',
    'properties.group.id' = 'activity-interest-application',
    'scan.startup.mode' = 'earliest-offset',
    'format' = 'json'
);

CREATE TABLE app_interest_output (
    account_id STRING,
    category STRING,
    window_start TIMESTAMP(3),
    window_end TIMESTAMP(3),
    view_count BIGINT,
    dwell_ms BIGINT,
    share_clicks BIGINT,
    score BIGINT
) WITH (
    'connector' = 'kafka',
    'topic' = 'activity-interest-windows',
    'properties.bootstrap.servers' = 'kafka:9092',
    'format' = 'json'
);

-- 每个一分钟窗口内按用户和事件编号去重。
CREATE VIEW unique_behavior AS
SELECT account_id, category, event_type, duration_ms, window_time AS dedup_time
FROM (
    SELECT *, ROW_NUMBER() OVER (
        PARTITION BY window_start, window_end, account_id, event_id ORDER BY event_time ASC
    ) AS row_num
    -- 先按事件时间开窗去重，避免同一行为在窗口内被重复计入兴趣分。
    FROM TABLE(TUMBLE(TABLE activity_behavior, DESCRIPTOR(event_time), INTERVAL '1' MINUTE))
    WHERE event_id IS NOT NULL
)
WHERE row_num = 1;

-- 按用户、类别和一分钟窗口计算完整聚合结果。
-- 注意：当前流计算未包含点击事件，应用内画像为点击加一分。
-- 按账号和类别汇总行为，撤销点赞或收藏时扣回对应分值。
INSERT INTO app_interest_output
SELECT account_id, category, window_start, window_end,
       SUM(CAST(CASE WHEN event_type = 'view' THEN 1 ELSE 0 END AS BIGINT)),
       SUM(CAST(CASE WHEN event_type = 'dwell' THEN duration_ms ELSE 0 END AS BIGINT)),
       SUM(CAST(CASE WHEN event_type = 'share_clicked' THEN 1 ELSE 0 END AS BIGINT)),
       SUM(CAST(CASE WHEN event_type = 'view' THEN 1
                     WHEN event_type = 'dwell' AND duration_ms >= 30000 THEN 2
                     WHEN event_type IN ('share_clicked', 'like') THEN 3
                     WHEN event_type = 'favorite' THEN 5
                     WHEN event_type = 'like_removed' THEN -3
                     WHEN event_type = 'favorite_removed' THEN -5 ELSE 0 END AS BIGINT))
FROM TABLE(TUMBLE(TABLE unique_behavior, DESCRIPTOR(dedup_time), INTERVAL '1' MINUTE))
WHERE event_type IN ('view', 'dwell', 'share_clicked', 'like', 'favorite', 'like_removed', 'favorite_removed')
GROUP BY account_id, category, window_start, window_end;
