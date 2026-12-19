-- UUID changes even if a deleted dictionary code is re-created.
ALTER TABLE workspace_dictionary ADD COLUMN version uuid NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE private_contacts ADD COLUMN version bigint NOT NULL DEFAULT 1 CHECK (version > 0);

-- Each organization advances only its own cache namespace in the writing transaction.
DROP TRIGGER activity_cache ON activities;
DROP TRIGGER class_cache ON activity_classes;
DROP TRIGGER dictionary_cache ON workspace_dictionary;
DROP FUNCTION workspace_invalidate();
CREATE TABLE workspace_org_revisions (
    organization_id varchar(32) NOT NULL,
    kind text NOT NULL,
    revision uuid NOT NULL DEFAULT gen_random_uuid(),
    PRIMARY KEY(organization_id,kind)
);

CREATE FUNCTION bump_workspace_revision(org varchar, category text) RETURNS void LANGUAGE sql AS $$
    INSERT INTO workspace_org_revisions(organization_id,kind)
    SELECT org,category WHERE org IS NOT NULL
    ON CONFLICT(organization_id,kind) DO UPDATE SET revision=gen_random_uuid();
$$;

CREATE FUNCTION invalidate_workspace_org() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    previous_org varchar(32);
    next_org varchar(32);
BEGIN
    IF TG_OP <> 'INSERT' THEN previous_org := OLD.organization_id; END IF;
    IF TG_OP <> 'DELETE' THEN next_org := NEW.organization_id; END IF;
    PERFORM bump_workspace_revision(previous_org, TG_ARGV[0]);
    IF next_org IS DISTINCT FROM previous_org THEN
        PERFORM bump_workspace_revision(next_org, TG_ARGV[0]);
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION invalidate_workspace_activity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM bump_workspace_revision(organization_id,'activities')
    FROM activity_classes WHERE activity_id=COALESCE(NEW.id, OLD.id);
    RETURN NULL;
END $$;
CREATE TRIGGER activity_cache AFTER INSERT OR UPDATE OF title,status,created_at OR DELETE ON activities
FOR EACH ROW EXECUTE FUNCTION invalidate_workspace_activity();
CREATE TRIGGER class_cache AFTER INSERT OR UPDATE OR DELETE ON activity_classes
FOR EACH ROW EXECUTE FUNCTION invalidate_workspace_org('activities');
CREATE TRIGGER dictionary_cache AFTER INSERT OR UPDATE OR DELETE ON workspace_dictionary
FOR EACH ROW EXECUTE FUNCTION invalidate_workspace_org('dictionary');
CREATE INDEX IF NOT EXISTS auth_sessions_expiry_idx ON auth_sessions(expires_at);
