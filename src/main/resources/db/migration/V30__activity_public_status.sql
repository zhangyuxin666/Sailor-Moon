-- 业务流程仍使用 activities.status。公开状态只覆盖已发布活动的展示和统计。
ALTER TABLE activity_classes
    ADD COLUMN public_code varchar(40),
    ADD COLUMN public_revision uuid NOT NULL DEFAULT gen_random_uuid(),
    ADD CONSTRAINT activity_public_code_fk FOREIGN KEY (organization_id,public_code)
        REFERENCES workspace_dictionary(organization_id,code) ON DELETE SET NULL (public_code);

CREATE INDEX activity_public_code_idx ON activity_classes(organization_id,public_code)
    WHERE public_code IS NOT NULL;

CREATE VIEW selectable_activity_status AS
    SELECT organization_id, code, label, version FROM workspace_dictionary
    WHERE enabled AND code NOT IN ('queued','running','waiting_input','ready','failed','finished','cancelled','pending','succeeded');

CREATE VIEW activity_public_status AS
    SELECT c.activity_id, a.status AS workflow_status,
           coalesce(custom.code,a.status) AS code, coalesce(custom.label,standard.label) AS label
    FROM activity_classes c JOIN activities a ON a.id=c.activity_id
    LEFT JOIN selectable_activity_status custom ON a.status='ready'
        AND custom.organization_id=c.organization_id AND custom.code=c.public_code
    LEFT JOIN workspace_dictionary standard ON standard.organization_id=c.organization_id
        AND standard.code=a.status AND standard.enabled;

-- 停用即解除绑定，避免重新启用时把旧活动意外改回延期。
CREATE FUNCTION clear_disabled_public_status() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE activity_classes SET public_code=NULL WHERE organization_id=NEW.organization_id AND public_code=NEW.code;
    RETURN NEW;
END $$;
CREATE TRIGGER clear_disabled_public_status AFTER UPDATE OF enabled ON workspace_dictionary
    FOR EACH ROW WHEN (OLD.enabled AND NOT NEW.enabled) EXECUTE FUNCTION clear_disabled_public_status();

CREATE FUNCTION refresh_public_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.public_revision := gen_random_uuid();
    RETURN NEW;
END $$;
CREATE TRIGGER refresh_public_revision BEFORE UPDATE OF public_code ON activity_classes
    FOR EACH ROW EXECUTE FUNCTION refresh_public_revision();
CREATE TRIGGER public_status_analytics AFTER UPDATE OF public_code ON activity_classes
    FOR EACH STATEMENT EXECUTE FUNCTION notify_analytics_change();
CREATE TRIGGER dictionary_analytics AFTER INSERT OR DELETE OR UPDATE ON workspace_dictionary
    FOR EACH STATEMENT EXECUTE FUNCTION notify_analytics_change();
