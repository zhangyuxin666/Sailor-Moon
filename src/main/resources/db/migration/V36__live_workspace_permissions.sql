-- 每个组织独立记录成员授权版本，班级范围改变但菜单不变时，客户端也能发现变化。
ALTER TABLE organization_members ADD COLUMN workspace_version bigint NOT NULL DEFAULT 0;

-- PostgreSQL 在提交后才投递，回滚不会通知客户端。权限详情仍由当前会话单独查询。
CREATE FUNCTION notify_workspace_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_notify('workspace_changed', NEW.account_id);
    RETURN NULL;
END $$;
CREATE TRIGGER workspace_changed AFTER UPDATE OF workspace_version ON organization_members
    FOR EACH ROW WHEN (NEW.workspace_version IS DISTINCT FROM OLD.workspace_version)
    EXECUTE FUNCTION notify_workspace_changed();
