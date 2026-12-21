-- 会话日志按账号查最早加入的组织，原主键的首列是组织编号。
CREATE INDEX ix_organization_members_account_created
    ON organization_members(account_id, created_at) INCLUDE (organization_id);
