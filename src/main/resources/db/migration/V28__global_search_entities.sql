-- Expand the durable search outbox to classes, activity tasks, class assignments and templates.

ALTER TABLE search_sync_outbox
    DROP CONSTRAINT IF EXISTS search_sync_outbox_aggregate_type_check;

ALTER TABLE search_sync_outbox
    ADD CONSTRAINT search_sync_outbox_aggregate_type_check
    CHECK (aggregate_type IN ('activity','knowledge','class','task','todo','template'));

CREATE OR REPLACE FUNCTION enqueue_search_sync_event() RETURNS trigger AS $$
DECLARE
    entity_type TEXT;
    resource_id TEXT;
BEGIN
    IF TG_TABLE_NAME = 'rag_documents' THEN
        entity_type := 'knowledge';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id::text ELSE NEW.id::text END;
    ELSIF TG_TABLE_NAME = 'activities' THEN
        entity_type := 'activity';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id::text ELSE NEW.id::text END;
    ELSIF TG_TABLE_NAME = 'activity_classes' THEN
        entity_type := 'activity';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.activity_id::text ELSE NEW.activity_id::text END;
    ELSIF TG_TABLE_NAME = 'classes' THEN
        entity_type := 'class';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id::text ELSE NEW.id::text END;
    ELSIF TG_TABLE_NAME = 'class_organizations' THEN
        entity_type := 'class';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.class_id::text ELSE NEW.class_id::text END;
    ELSIF TG_TABLE_NAME = 'tasks' THEN
        entity_type := 'task';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id::text ELSE NEW.id::text END;
    ELSIF TG_TABLE_NAME = 'activity_task_assignees' THEN
        entity_type := 'task';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.task_id::text ELSE NEW.task_id::text END;
    ELSIF TG_TABLE_NAME = 'todos' THEN
        entity_type := 'todo';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id::text ELSE NEW.id::text END;
    ELSIF TG_TABLE_NAME = 'todo_assignees' THEN
        entity_type := 'todo';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.todo_id::text ELSE NEW.todo_id::text END;
    ELSIF TG_TABLE_NAME = 'business_templates' THEN
        entity_type := 'template';
        resource_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id::text ELSE NEW.id::text END;
    ELSE
        RETURN NULL;
    END IF;

    INSERT INTO search_sync_outbox(aggregate_type, aggregate_id, operation)
    VALUES (entity_type, resource_id, TG_OP);

    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_search_sync_classes ON classes;
CREATE TRIGGER trg_search_sync_classes
    AFTER INSERT OR UPDATE OR DELETE ON classes
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();

DROP TRIGGER IF EXISTS trg_search_sync_class_organizations ON class_organizations;
CREATE TRIGGER trg_search_sync_class_organizations
    AFTER INSERT OR UPDATE OR DELETE ON class_organizations
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();

DROP TRIGGER IF EXISTS trg_search_sync_activity_classes ON activity_classes;
CREATE TRIGGER trg_search_sync_activity_classes
    AFTER INSERT OR UPDATE OR DELETE ON activity_classes
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();

DROP TRIGGER IF EXISTS trg_search_sync_tasks ON tasks;
CREATE TRIGGER trg_search_sync_tasks
    AFTER INSERT OR UPDATE OR DELETE ON tasks
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();

DROP TRIGGER IF EXISTS trg_search_sync_activity_task_assignees ON activity_task_assignees;
CREATE TRIGGER trg_search_sync_activity_task_assignees
    AFTER INSERT OR UPDATE OR DELETE ON activity_task_assignees
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();

DROP TRIGGER IF EXISTS trg_search_sync_todos ON todos;
CREATE TRIGGER trg_search_sync_todos
    AFTER INSERT OR UPDATE OR DELETE ON todos
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();

DROP TRIGGER IF EXISTS trg_search_sync_todo_assignees ON todo_assignees;
CREATE TRIGGER trg_search_sync_todo_assignees
    AFTER INSERT OR UPDATE OR DELETE ON todo_assignees
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();

DROP TRIGGER IF EXISTS trg_search_sync_business_templates ON business_templates;
CREATE TRIGGER trg_search_sync_business_templates
    AFTER INSERT OR UPDATE OR DELETE ON business_templates
    FOR EACH ROW EXECUTE FUNCTION enqueue_search_sync_event();
