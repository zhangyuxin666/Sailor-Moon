-- 报名页与限额校验只统计有效记录。独立索引避免扫描已取消记录及问卷正文。
CREATE INDEX ix_registration_active_form ON registrations(form_id) WHERE status='active';

-- 历史重复报名可能没有 identity_key，不能仅检查新记录的唯一索引。
CREATE INDEX ix_registration_legacy_form ON registrations(form_id)
    WHERE status='active' AND identity_key IS NULL;
