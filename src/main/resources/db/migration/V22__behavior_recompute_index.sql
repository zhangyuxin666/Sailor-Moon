-- 画像对账任务：先按 occurred_at 找最近活跃账号，再按 (account_id, occurred_at) 扫描近 30 天明细
CREATE INDEX IF NOT EXISTS ix_behavior_events_occurred ON behavior_events (occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_behavior_events_account_occurred ON behavior_events (account_id, occurred_at DESC);
