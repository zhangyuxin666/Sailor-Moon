-- 登录账号报名与公开表报名共用 registrations，统一计算容量并保留历史记录。
ALTER TABLE registrations ADD COLUMN IF NOT EXISTS account_id VARCHAR(32) REFERENCES accounts(id);
CREATE UNIQUE INDEX IF NOT EXISTS uq_active_registration_account ON registrations(form_id, account_id)
    WHERE account_id IS NOT NULL AND status='active';
CREATE INDEX IF NOT EXISTS ix_registration_account_status ON registrations(account_id, status);
