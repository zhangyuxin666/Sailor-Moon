CREATE TABLE workspace_roles (
    organization_id varchar(32) REFERENCES organizations(id) ON DELETE CASCADE,
    id varchar(32) NOT NULL,
    name varchar(40) NOT NULL,
    permissions text NOT NULL,
    PRIMARY KEY (organization_id,id),
    UNIQUE (organization_id,name)
);
CREATE TABLE workspace_grants (
    organization_id varchar(32),
    account_id varchar(32),
    role_id varchar(32) NOT NULL,
    PRIMARY KEY (organization_id,account_id),
    FOREIGN KEY (organization_id,account_id) REFERENCES organization_members ON DELETE CASCADE,
    FOREIGN KEY (organization_id,role_id) REFERENCES workspace_roles ON DELETE CASCADE
);
CREATE TABLE workspace_dictionary (
    organization_id varchar(32) REFERENCES organizations(id) ON DELETE CASCADE,
    code varchar(40),
    label varchar(60) NOT NULL,
    enabled boolean NOT NULL,
    PRIMARY KEY (organization_id,code)
);
CREATE TABLE private_contacts (
    account_id varchar(32) PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    ciphertext text NOT NULL
);
CREATE TABLE workspace_keys (purpose text PRIMARY KEY, ciphertext text NOT NULL);

-- Change cache namespaces in the same transaction as the source rows.
CREATE TABLE workspace_revisions (kind text PRIMARY KEY, revision uuid NOT NULL DEFAULT gen_random_uuid());
INSERT INTO workspace_revisions(kind) VALUES ('activities'), ('dictionary');
CREATE FUNCTION workspace_invalidate() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE workspace_revisions SET revision=gen_random_uuid() WHERE kind=TG_ARGV[0];
    RETURN NULL;
END $$;
CREATE TRIGGER activity_cache AFTER INSERT OR UPDATE OR DELETE ON activities
FOR EACH STATEMENT EXECUTE FUNCTION workspace_invalidate('activities');
CREATE TRIGGER class_cache AFTER INSERT OR UPDATE OR DELETE ON activity_classes
FOR EACH STATEMENT EXECUTE FUNCTION workspace_invalidate('activities');
CREATE TRIGGER dictionary_cache AFTER INSERT OR UPDATE OR DELETE ON workspace_dictionary
FOR EACH STATEMENT EXECUTE FUNCTION workspace_invalidate('dictionary');
CREATE FUNCTION clear_private_contact() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM private_contacts WHERE account_id=NEW.id;
    RETURN NEW;
END $$;
CREATE TRIGGER account_contact AFTER UPDATE OF status ON accounts
FOR EACH ROW WHEN (NEW.status='deleted') EXECUTE FUNCTION clear_private_contact();
