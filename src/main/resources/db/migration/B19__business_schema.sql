-- 构建空库至 V19。各段保留原始 SQL，以便 Flyway 校验和升级已有数据库。

-- @legacy-migration V1__business_schema.sql
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS activities (
    id VARCHAR(32) PRIMARY KEY,
    user_id VARCHAR(80) NOT NULL,
    title VARCHAR(255) NOT NULL,
    raw_input TEXT NOT NULL,
    plan_json TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'queued',
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_activities_user_id ON activities(user_id);

CREATE TABLE IF NOT EXISTS background_jobs (
    id VARCHAR(32) PRIMARY KEY,
    kind VARCHAR(40) NOT NULL,
    ref_id VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    error TEXT,
    created_at VARCHAR(40) NOT NULL,
    started_at VARCHAR(40),
    finished_at VARCHAR(40),
    CONSTRAINT uq_job_kind_ref UNIQUE(kind, ref_id)
);
CREATE INDEX IF NOT EXISTS ix_background_jobs_status ON background_jobs(status);

CREATE TABLE IF NOT EXISTS steps (
    id BIGSERIAL PRIMARY KEY,
    activity_id VARCHAR(32) NOT NULL,
    step VARCHAR(80) NOT NULL,
    status VARCHAR(32) NOT NULL,
    detail TEXT,
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_steps_activity_id ON steps(activity_id);

CREATE TABLE IF NOT EXISTS tasks (
    id VARCHAR(32) PRIMARY KEY,
    activity_id VARCHAR(32) NOT NULL,
    title VARCHAR(255) NOT NULL,
    assignee VARCHAR(120) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'pending',
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_tasks_activity_id ON tasks(activity_id);

CREATE TABLE IF NOT EXISTS forms (
    id VARCHAR(32) PRIMARY KEY,
    activity_id VARCHAR(32) NOT NULL,
    title VARCHAR(255) NOT NULL,
    fields_json TEXT NOT NULL,
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_forms_activity_id ON forms(activity_id);

CREATE TABLE IF NOT EXISTS registrations (
    id BIGSERIAL PRIMARY KEY,
    form_id VARCHAR(32) NOT NULL,
    name VARCHAR(120) NOT NULL,
    contact VARCHAR(255) NOT NULL,
    extra_json TEXT,
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_registrations_form_id ON registrations(form_id);

CREATE TABLE IF NOT EXISTS reminders (
    id VARCHAR(32) PRIMARY KEY,
    activity_id VARCHAR(32) NOT NULL,
    message TEXT NOT NULL,
    remind_at VARCHAR(40) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'scheduled',
    created_at VARCHAR(40) NOT NULL,
    CONSTRAINT uq_reminder_activity_time UNIQUE(activity_id, remind_at)
);
CREATE INDEX IF NOT EXISTS ix_reminders_status_time ON reminders(status, remind_at);

CREATE TABLE IF NOT EXISTS messages (
    id BIGSERIAL PRIMARY KEY,
    activity_id VARCHAR(32),
    recipient VARCHAR(255) NOT NULL,
    content TEXT NOT NULL,
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS qq_bindings (
    group_openid VARCHAR(255) PRIMARY KEY,
    user_id VARCHAR(80) NOT NULL,
    group_label VARCHAR(255),
    status VARCHAR(32) NOT NULL DEFAULT 'active',
    last_seen_at VARCHAR(40) NOT NULL,
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_qq_bindings_user_id ON qq_bindings(user_id);

CREATE TABLE IF NOT EXISTS qq_binding_codes (
    code VARCHAR(12) PRIMARY KEY,
    user_id VARCHAR(80) NOT NULL,
    expires_at VARCHAR(40) NOT NULL,
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS activity_channels (
    activity_id VARCHAR(32) PRIMARY KEY,
    user_id VARCHAR(80) NOT NULL,
    group_openid VARCHAR(255) NOT NULL,
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS activity_classes (
    activity_id VARCHAR(32) PRIMARY KEY,
    class_id VARCHAR(32) NOT NULL,
    organization_id VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS activity_task_assignees (
    task_id VARCHAR(32) PRIMARY KEY,
    account_id VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS activity_workflows (
    activity_id VARCHAR(32) PRIMARY KEY,
    config_json TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS agent_drafts (
    id VARCHAR(32) PRIMARY KEY,
    organization_id VARCHAR(32) NOT NULL,
    class_id VARCHAR(32) NOT NULL,
    creator_id VARCHAR(32) NOT NULL,
    raw_input TEXT NOT NULL,
    intent_type VARCHAR(32) NOT NULL,
    complexity VARCHAR(32) NOT NULL,
    draft_json TEXT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'draft',
    result_type VARCHAR(32),
    result_id VARCHAR(64),
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS delivery_events (
    id VARCHAR(32) PRIMARY KEY,
    activity_id VARCHAR(32) NOT NULL,
    kind VARCHAR(64) NOT NULL,
    channel VARCHAR(32) NOT NULL,
    target VARCHAR(255) NOT NULL,
    content TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    external_id VARCHAR(255),
    error TEXT,
    created_at VARCHAR(40) NOT NULL,
    completed_at VARCHAR(40)
);

CREATE TABLE IF NOT EXISTS qq_inbound_events (
    message_id VARCHAR(255) PRIMARY KEY,
    group_openid VARCHAR(255) NOT NULL,
    sender_openid VARCHAR(255),
    sender_name VARCHAR(255),
    content TEXT NOT NULL,
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS integration_state (
    key VARCHAR(80) PRIMARY KEY,
    value_json TEXT NOT NULL,
    updated_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS accounts (
    id VARCHAR(32) PRIMARY KEY,
    username VARCHAR(80) NOT NULL UNIQUE,
    display_name VARCHAR(120) NOT NULL,
    student_no VARCHAR(80),
    password_hash TEXT NOT NULL,
    role VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'active',
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS auth_sessions (
    token_hash VARCHAR(128) PRIMARY KEY,
    account_id VARCHAR(32) NOT NULL,
    expires_at VARCHAR(40) NOT NULL,
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_auth_sessions_account_id ON auth_sessions(account_id);

CREATE TABLE IF NOT EXISTS classes (
    id VARCHAR(32) PRIMARY KEY,
    name VARCHAR(160) NOT NULL,
    manager_id VARCHAR(32) NOT NULL,
    qq_group_openid VARCHAR(255),
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS class_members (
    class_id VARCHAR(32) NOT NULL,
    account_id VARCHAR(32) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    PRIMARY KEY(class_id, account_id)
);

CREATE TABLE IF NOT EXISTS todos (
    id VARCHAR(32) PRIMARY KEY,
    class_id VARCHAR(32) NOT NULL,
    creator_id VARCHAR(32) NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    kind VARCHAR(32) NOT NULL DEFAULT 'homework',
    deadline VARCHAR(40) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'open',
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS todo_assignees (
    todo_id VARCHAR(32) NOT NULL,
    account_id VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'pending',
    note TEXT,
    file_path TEXT,
    original_filename VARCHAR(255),
    submitted_at VARCHAR(40),
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY(todo_id, account_id)
);

CREATE TABLE IF NOT EXISTS todo_reminders (
    id VARCHAR(32) PRIMARY KEY,
    todo_id VARCHAR(32) NOT NULL,
    remind_at VARCHAR(40) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'scheduled',
    created_at VARCHAR(40) NOT NULL,
    CONSTRAINT uq_todo_reminder UNIQUE(todo_id, remind_at)
);

CREATE TABLE IF NOT EXISTS classroom_deliveries (
    id VARCHAR(32) PRIMARY KEY,
    todo_id VARCHAR(32) NOT NULL,
    kind VARCHAR(64) NOT NULL,
    content TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    external_id VARCHAR(255),
    error TEXT,
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS organizations (
    id VARCHAR(32) PRIMARY KEY,
    name VARCHAR(160) NOT NULL,
    owner_account_id VARCHAR(32) NOT NULL,
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS organization_members (
    organization_id VARCHAR(32) NOT NULL,
    account_id VARCHAR(32) NOT NULL,
    role VARCHAR(32) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    PRIMARY KEY(organization_id, account_id)
);

CREATE TABLE IF NOT EXISTS class_organizations (
    class_id VARCHAR(32) PRIMARY KEY,
    organization_id VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS account_security (
    account_id VARCHAR(32) PRIMARY KEY,
    force_password_change INTEGER NOT NULL DEFAULT 0,
    failed_logins INTEGER NOT NULL DEFAULT 0,
    locked_until VARCHAR(40),
    password_changed_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS privacy_consents (
    account_id VARCHAR(32) PRIMARY KEY,
    policy_version VARCHAR(20) NOT NULL,
    accepted_at VARCHAR(40) NOT NULL,
    ip_address VARCHAR(80)
);

CREATE TABLE IF NOT EXISTS audit_logs (
    id VARCHAR(32) PRIMARY KEY,
    organization_id VARCHAR(32),
    account_id VARCHAR(32),
    action VARCHAR(120) NOT NULL,
    resource_type VARCHAR(80),
    resource_id VARCHAR(64),
    detail_json TEXT,
    ip_address VARCHAR(80),
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_audit_org_created ON audit_logs(organization_id, created_at);

CREATE TABLE IF NOT EXISTS file_assets (
    id VARCHAR(32) PRIMARY KEY,
    todo_id VARCHAR(32) NOT NULL,
    account_id VARCHAR(32) NOT NULL,
    storage_key TEXT NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    content_type VARCHAR(160),
    size_bytes BIGINT NOT NULL,
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS idempotency_keys (
    key VARCHAR(255) PRIMARY KEY,
    tool_name VARCHAR(100) NOT NULL,
    result_json TEXT NOT NULL,
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS rag_documents (
    id UUID PRIMARY KEY,
    organization_id VARCHAR(32),
    source VARCHAR(500) NOT NULL,
    content TEXT NOT NULL,
    metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    embedding vector(1536) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_rag_documents_organization ON rag_documents(organization_id);
CREATE INDEX IF NOT EXISTS ix_rag_documents_embedding
    ON rag_documents USING hnsw (embedding vector_cosine_ops);

-- @legacy-migration V2__agent_reliability.sql
ALTER TABLE background_jobs ADD COLUMN IF NOT EXISTS next_attempt_at VARCHAR(40);
ALTER TABLE background_jobs ADD COLUMN IF NOT EXISTS locked_by VARCHAR(80);
ALTER TABLE background_jobs ADD COLUMN IF NOT EXISTS heartbeat_at VARCHAR(40);
ALTER TABLE background_jobs ADD COLUMN IF NOT EXISTS updated_at VARCHAR(40);

UPDATE background_jobs SET updated_at = COALESCE(finished_at, started_at, created_at)
WHERE updated_at IS NULL;

CREATE INDEX IF NOT EXISTS ix_background_jobs_claim
    ON background_jobs(status, next_attempt_at, created_at);

ALTER TABLE steps ADD COLUMN IF NOT EXISTS phase VARCHAR(32) NOT NULL DEFAULT 'execution';
ALTER TABLE steps ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(255);
ALTER TABLE steps ADD COLUMN IF NOT EXISTS input_json TEXT;
ALTER TABLE steps ADD COLUMN IF NOT EXISTS output_json TEXT;
ALTER TABLE steps ADD COLUMN IF NOT EXISTS error TEXT;
ALTER TABLE steps ADD COLUMN IF NOT EXISTS attempts INTEGER NOT NULL DEFAULT 1;

CREATE INDEX IF NOT EXISTS ix_steps_activity_phase ON steps(activity_id, phase, id);
CREATE UNIQUE INDEX IF NOT EXISTS ux_steps_activity_idempotency
    ON steps(activity_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE TABLE IF NOT EXISTS agent_runs (
    id VARCHAR(32) PRIMARY KEY,
    kind VARCHAR(40) NOT NULL,
    ref_id VARCHAR(64) NOT NULL,
    organization_id VARCHAR(32),
    actor_id VARCHAR(32),
    status VARCHAR(32) NOT NULL DEFAULT 'queued',
    phase VARCHAR(32) NOT NULL DEFAULT 'planning',
    plan_json TEXT,
    result_json TEXT,
    error TEXT,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    CONSTRAINT uq_agent_run_kind_ref UNIQUE(kind, ref_id)
);
CREATE INDEX IF NOT EXISTS ix_agent_runs_org_created ON agent_runs(organization_id, created_at);

ALTER TABLE rag_documents ADD COLUMN IF NOT EXISTS content_hash VARCHAR(64);
ALTER TABLE rag_documents ADD COLUMN IF NOT EXISTS created_by VARCHAR(32);
CREATE UNIQUE INDEX IF NOT EXISTS ux_rag_documents_scope_hash
    ON rag_documents(COALESCE(organization_id, ''), content_hash)
    WHERE content_hash IS NOT NULL;

-- @legacy-migration V3__run_protocol.sql
-- V3: 统一工作流状态，并加入编排协议字段。
--
-- 只动 agent_runs（业务工作流），不动 background_jobs（执行队列）：
--   agent_runs      pending / running / waiting_input / succeeded / failed / cancelled
--   background_jobs queued  / running / succeeded / failed
-- 也不动 activities.status，那是活动自身的状态，前端依赖它显示“排队中”。

-- 1. 默认值从 queued 改为 pending。
ALTER TABLE agent_runs ALTER COLUMN status SET DEFAULT 'pending';-- DEFAULT —— 数据库默认值

-- 2. 历史状态合并：queued 和 retrying 都表示“还没跑完，等待执行”。
UPDATE agent_runs SET status = 'pending' WHERE status IN ('queued', 'retrying');

-- 3. 编排协议字段：上下文、最终结果、取消时间。
ALTER TABLE agent_runs ADD COLUMN IF NOT EXISTS context_json TEXT;
ALTER TABLE agent_runs ADD COLUMN IF NOT EXISTS resolution_json TEXT;
ALTER TABLE agent_runs ADD COLUMN IF NOT EXISTS cancelled_at VARCHAR(40);

-- 4. 状态约束：把合法取值锁死在 6 个之内。
--    Postgres 不支持 ADD CONSTRAINT IF NOT EXISTS，用条件判断保证重复执行安全。
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_agent_runs_status'
          AND conrelid = 'agent_runs'::regclass
    ) THEN
        ALTER TABLE agent_runs ADD CONSTRAINT ck_agent_runs_status
            CHECK (status IN ('pending', 'running', 'waiting_input', 'succeeded', 'failed', 'cancelled'));
    END IF;
END
$$;

-- @legacy-migration V4__run_input.sql
-- T3: preserve supplemental user input for a paused run.
ALTER TABLE agent_runs ADD COLUMN IF NOT EXISTS input_json TEXT;

-- @legacy-migration V5__activity_management.sql
ALTER TABLE forms ADD COLUMN capacity INTEGER CHECK (capacity IS NULL OR capacity BETWEEN 1 AND 100000);
ALTER TABLE forms ADD COLUMN registration_deadline VARCHAR(40);
ALTER TABLE forms ADD COLUMN registration_status VARCHAR(16) NOT NULL DEFAULT 'open' CHECK (registration_status IN ('open','closed'));
ALTER TABLE forms ADD COLUMN version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE registrations ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active','cancelled'));
ALTER TABLE registrations ADD COLUMN identity_key VARCHAR(64);
ALTER TABLE registrations ADD COLUMN request_id VARCHAR(80);
ALTER TABLE registrations ADD COLUMN cancel_token_hash VARCHAR(64);
ALTER TABLE registrations ADD COLUMN cancelled_at VARCHAR(40);
WITH identities AS (
 SELECT id, encode(sha256(convert_to(lower(trim(normalize(name,NFKC))) || E'\n' ||
 lower(regexp_replace(normalize(contact,NFKC),'\s','','g')),'UTF8')),'hex') AS identity,
 row_number() OVER (PARTITION BY form_id,lower(trim(normalize(name,NFKC))),lower(regexp_replace(normalize(contact,NFKC),'\s','','g')) ORDER BY id) AS ordinal
 FROM registrations
) UPDATE registrations r SET identity_key=i.identity FROM identities i WHERE r.id=i.id AND i.ordinal=1;
CREATE UNIQUE INDEX uq_active_registration_identity ON registrations(form_id,identity_key) WHERE status='active' AND identity_key IS NOT NULL;
CREATE UNIQUE INDEX uq_registration_request ON registrations(form_id,request_id) WHERE request_id IS NOT NULL;
ALTER TABLE activities ADD COLUMN version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE activities ADD COLUMN cancelled_at VARCHAR(40);
ALTER TABLE activities ADD COLUMN cancel_reason TEXT;
ALTER TABLE tasks ADD COLUMN description TEXT NOT NULL DEFAULT '';
ALTER TABLE tasks ADD COLUMN deadline VARCHAR(40);
ALTER TABLE tasks ADD COLUMN priority VARCHAR(16) NOT NULL DEFAULT 'normal' CHECK (priority IN ('low','normal','high','urgent'));
ALTER TABLE tasks ADD COLUMN version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE tasks ADD COLUMN plan_key VARCHAR(80);
ALTER TABLE tasks ADD COLUMN unassigned_reason TEXT;
UPDATE tasks SET plan_key='legacy:'||id;
CREATE UNIQUE INDEX uq_activity_plan_task ON tasks(activity_id,plan_key) WHERE plan_key IS NOT NULL;
CREATE TABLE task_dependencies (
 task_id VARCHAR(32) REFERENCES tasks(id) ON DELETE CASCADE,
 depends_on_id VARCHAR(32) REFERENCES tasks(id) ON DELETE CASCADE,
 PRIMARY KEY(task_id,depends_on_id), CHECK(task_id<>depends_on_id)
);
ALTER TABLE messages ADD COLUMN recipient_account_id VARCHAR(32);
CREATE INDEX ix_messages_account ON messages(recipient_account_id,id);
CREATE TABLE activity_changes (
 id VARCHAR(32) PRIMARY KEY, activity_id VARCHAR(32) NOT NULL, request_id VARCHAR(80) NOT NULL,
 kind VARCHAR(40) NOT NULL, actor_id VARCHAR(32) NOT NULL, payload_json TEXT NOT NULL,
 result_json TEXT NOT NULL, content TEXT NOT NULL, notification_status VARCHAR(20) NOT NULL DEFAULT 'pending',
 error TEXT, created_at VARCHAR(40) NOT NULL, completed_at VARCHAR(40),
 UNIQUE(activity_id,request_id)
);

-- @legacy-migration V6__reliable_execution.sql
ALTER TABLE background_jobs ADD COLUMN worker_instance VARCHAR(120);
ALTER TABLE background_jobs ADD COLUMN lease_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE background_jobs ADD COLUMN lease_until TIMESTAMPTZ;
ALTER TABLE background_jobs ADD COLUMN deadline_at TIMESTAMPTZ;
CREATE INDEX ix_jobs_lease ON background_jobs(lease_until) WHERE status='running';
-- Pre-upgrade executions have no lease and are recovered at the next scan.
UPDATE background_jobs SET lease_until=clock_timestamp() WHERE status='running';
CREATE TABLE outbound_deliveries (
 logical_key VARCHAR(200) PRIMARY KEY, payload_hash VARCHAR(64) NOT NULL,
 group_openid VARCHAR(255) NOT NULL, content TEXT NOT NULL,
 status VARCHAR(16) NOT NULL CHECK(status IN ('sending','sent','failed','unknown')),
 external_id TEXT, error TEXT, attempts INTEGER NOT NULL DEFAULT 1,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
ALTER TABLE delivery_events ADD COLUMN logical_key VARCHAR(200);
CREATE UNIQUE INDEX uq_delivery_logical ON delivery_events(logical_key) WHERE logical_key IS NOT NULL;
ALTER TABLE reminders ADD COLUMN error TEXT;
ALTER TABLE todo_reminders ADD COLUMN error TEXT;

ALTER TABLE classroom_deliveries ADD COLUMN logical_key VARCHAR(200);
CREATE UNIQUE INDEX uq_classroom_delivery_logical ON classroom_deliveries(logical_key) WHERE logical_key IS NOT NULL;

-- @legacy-migration V7__knowledge_and_recaps.sql
ALTER TABLE rag_documents ADD COLUMN version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE rag_documents ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp();
-- Historical vectors have no trustworthy embedding profile. Preserve them for explicit reindexing.
ALTER TABLE rag_documents ADD COLUMN embedding_profile VARCHAR(160) NOT NULL DEFAULT 'legacy_unknown';
CREATE TABLE activity_recaps (
 id VARCHAR(32) PRIMARY KEY,activity_id VARCHAR(32) NOT NULL,version INTEGER NOT NULL,
 request_id VARCHAR(80) NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'generating',
 snapshot_json TEXT NOT NULL,body TEXT,generation_json TEXT,error TEXT,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),completed_at TIMESTAMPTZ,
 UNIQUE(activity_id,version),UNIQUE(activity_id,request_id)
);

-- @legacy-migration V8__participation_and_templates.sql
CREATE TABLE participation_settings(
 activity_id VARCHAR(32) PRIMARY KEY REFERENCES activities(id) ON DELETE CASCADE,
 attendance_open BOOLEAN NOT NULL DEFAULT false,feedback_open BOOLEAN NOT NULL DEFAULT false,
 version INTEGER NOT NULL DEFAULT 1,roster_confirmed BOOLEAN NOT NULL DEFAULT false
);
CREATE TABLE activity_participants(
 activity_id VARCHAR(32) REFERENCES activities(id) ON DELETE CASCADE,account_id VARCHAR(32) NOT NULL,added_at VARCHAR(40) NOT NULL,
 PRIMARY KEY(activity_id,account_id)
);
CREATE TABLE activity_check_ins(
 activity_id VARCHAR(32) NOT NULL,account_id VARCHAR(32) NOT NULL,checked_by VARCHAR(32) NOT NULL,checked_in_at VARCHAR(40) NOT NULL,
 PRIMARY KEY(activity_id,account_id),FOREIGN KEY(activity_id,account_id) REFERENCES activity_participants(activity_id,account_id) ON DELETE CASCADE
);
CREATE TABLE activity_feedback(
 activity_id VARCHAR(32) NOT NULL,account_id VARCHAR(32) NOT NULL,rating INTEGER NOT NULL CHECK(rating BETWEEN 1 AND 5),comment VARCHAR(2000) NOT NULL DEFAULT '',
 version INTEGER NOT NULL DEFAULT 1,created_at VARCHAR(40) NOT NULL,updated_at VARCHAR(40) NOT NULL,
 PRIMARY KEY(activity_id,account_id),FOREIGN KEY(activity_id,account_id) REFERENCES activity_participants(activity_id,account_id) ON DELETE CASCADE
);
CREATE TABLE participation_requests(
 activity_id VARCHAR(32) REFERENCES activities(id) ON DELETE CASCADE,actor_id VARCHAR(32) NOT NULL,request_id VARCHAR(80) NOT NULL,
 kind VARCHAR(40) NOT NULL,payload_json TEXT NOT NULL,result_json TEXT NOT NULL,created_at VARCHAR(40) NOT NULL,
 PRIMARY KEY(activity_id,actor_id,request_id)
);

CREATE TABLE business_templates (
 id VARCHAR(32) PRIMARY KEY,
 organization_id VARCHAR(32) NOT NULL,
 creator_id VARCHAR(32) NOT NULL,
 name VARCHAR(120) NOT NULL,
 description VARCHAR(1000) NOT NULL DEFAULT '',
 blueprint_json TEXT NOT NULL,
 version INTEGER NOT NULL DEFAULT 1 CHECK(version>0),
 created_at VARCHAR(40) NOT NULL,
 updated_at VARCHAR(40) NOT NULL
);
CREATE INDEX ix_templates_org ON business_templates(organization_id,updated_at);
CREATE TABLE template_applications (
 account_id VARCHAR(32) NOT NULL,
 request_id VARCHAR(80) NOT NULL,
 template_id VARCHAR(32) NOT NULL,
 class_id VARCHAR(32) NOT NULL,
 payload_hash VARCHAR(64) NOT NULL,
 draft_id VARCHAR(32) NOT NULL,
 created_at VARCHAR(40) NOT NULL,
 PRIMARY KEY(account_id,request_id)
);

-- @legacy-migration V9__file_center.sql
-- 文件中心：分片上传会话与分片记录
-- 支持大文件分片上传、断点续传、分片校验与秒传

CREATE TABLE IF NOT EXISTS upload_sessions (
    id                VARCHAR(32) PRIMARY KEY,
    account_id        VARCHAR(32) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    content_type      VARCHAR(160),
    size_bytes        BIGINT NOT NULL,
    chunk_size        INT NOT NULL,
    total_chunks      INT NOT NULL,
    file_sha256       VARCHAR(64),
    status            VARCHAR(16) NOT NULL DEFAULT 'uploading',
    created_at        VARCHAR(40) NOT NULL,
    updated_at        VARCHAR(40) NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_upload_sessions_account ON upload_sessions(account_id, status);

CREATE TABLE IF NOT EXISTS upload_chunks (
    session_id  VARCHAR(32) NOT NULL REFERENCES upload_sessions(id) ON DELETE CASCADE,
    chunk_index INT NOT NULL,
    size_bytes  BIGINT NOT NULL,
    sha256      VARCHAR(64) NOT NULL,
    created_at  VARCHAR(40) NOT NULL,
    PRIMARY KEY (session_id, chunk_index)
);

ALTER TABLE file_assets ADD COLUMN IF NOT EXISTS sha256 VARCHAR(64);
ALTER TABLE file_assets ADD COLUMN IF NOT EXISTS upload_id VARCHAR(32);
ALTER TABLE file_assets ADD COLUMN IF NOT EXISTS upload_mode VARCHAR(16) DEFAULT 'simple';

-- 文件中心里的文件不属于某个待办
ALTER TABLE file_assets ALTER COLUMN todo_id DROP NOT NULL;

CREATE INDEX IF NOT EXISTS ix_file_assets_account ON file_assets(account_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_file_assets_sha ON file_assets(account_id, sha256);

-- @legacy-migration V10__unique_completed_upload.sql
-- 完成请求重试只返回原文件；数据库约束防止同一会话产生重复文件。
CREATE UNIQUE INDEX IF NOT EXISTS ux_file_assets_upload ON file_assets(upload_id) WHERE upload_id IS NOT NULL;

-- @legacy-migration V11__rag_document_chunks.sql
-- Store the chunks produced from each RAG document.
CREATE TABLE IF NOT EXISTS rag_document_chunks (
    -- Unique identifier generated by the application for each chunk.
    id UUID PRIMARY KEY,

    -- Parent document. Removing the document also removes all of its chunks.
    document_id UUID NOT NULL
        REFERENCES rag_documents(id)
        ON DELETE CASCADE,

    -- Version of the parent document from which this chunk was generated.
    document_version INTEGER NOT NULL,

    -- Zero-based position of the chunk in the parent document.
    chunk_index INTEGER NOT NULL
        CHECK (chunk_index >= 0),

    -- Original text retained for prompt context and source citations.
    content TEXT NOT NULL
        CHECK (btrim(content) <> ''),

    -- Semantic vector used by pgvector similarity search.
    embedding vector(1536) NOT NULL,

    -- Identifies the embedding model/vector space used for this chunk.
    embedding_profile VARCHAR(160) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),

    -- A document can contain only one chunk at a given position.
    CONSTRAINT ux_rag_document_chunks_document_index
        UNIQUE (document_id, chunk_index)
);

-- Speeds up loading, replacing, and deleting all chunks of one document.
CREATE INDEX IF NOT EXISTS ix_rag_document_chunks_document
    ON rag_document_chunks(document_id);

-- Speeds up filtering to vectors created by the same embedding model.
CREATE INDEX IF NOT EXISTS ix_rag_document_chunks_profile
    ON rag_document_chunks(embedding_profile);

-- Enables efficient cosine-distance nearest-neighbour searches.
CREATE INDEX IF NOT EXISTS ix_rag_document_chunks_embedding
    ON rag_document_chunks
    USING hnsw (embedding vector_cosine_ops);

-- @legacy-migration V12__login_methods.sql
CREATE TABLE account_login_methods (
    account_id VARCHAR(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    provider VARCHAR(10) NOT NULL CHECK (provider IN ('phone', 'wechat')),
    subject VARCHAR(255) NOT NULL,
    PRIMARY KEY (account_id, provider),
    UNIQUE (provider, subject)
);

CREATE TABLE phone_login_challenges (
    id VARCHAR(32) PRIMARY KEY,
    account_id VARCHAR(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    phone VARCHAR(11) NOT NULL,
    binding_session_hash VARCHAR(128),
    code_hash VARCHAR(64) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_phone_login_challenges_expiry ON phone_login_challenges(expires_at);

CREATE TABLE wechat_login_states (
    state VARCHAR(32) PRIMARY KEY,
    browser_hash VARCHAR(64) NOT NULL,
    binding_account_id VARCHAR(32) REFERENCES accounts(id) ON DELETE CASCADE,
    binding_session_hash VARCHAR(128),
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_wechat_login_states_expiry ON wechat_login_states(expires_at);

CREATE TABLE login_method_limits (
    bucket VARCHAR(160) PRIMARY KEY,
    requests INTEGER NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_login_method_limits_expiry ON login_method_limits(expires_at);

-- @legacy-migration V13__analytics_notify.sql
-- 数据大屏实时推送：关键表变化时发出 PostgreSQL 通知。
-- 采用语句级触发器，一次批量写入只发一条通知，避免通知风暴。

CREATE OR REPLACE FUNCTION notify_analytics_change() RETURNS trigger AS $$
BEGIN
    PERFORM pg_notify('analytics_changed', TG_TABLE_NAME);
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_analytics_activities ON activities;
CREATE TRIGGER trg_analytics_activities
    AFTER INSERT OR UPDATE OR DELETE ON activities
    FOR EACH STATEMENT EXECUTE FUNCTION notify_analytics_change();

DROP TRIGGER IF EXISTS trg_analytics_tasks ON tasks;
CREATE TRIGGER trg_analytics_tasks
    AFTER INSERT OR UPDATE OR DELETE ON tasks
    FOR EACH STATEMENT EXECUTE FUNCTION notify_analytics_change();

DROP TRIGGER IF EXISTS trg_analytics_registrations ON registrations;
CREATE TRIGGER trg_analytics_registrations
    AFTER INSERT OR UPDATE OR DELETE ON registrations
    FOR EACH STATEMENT EXECUTE FUNCTION notify_analytics_change();

DROP TRIGGER IF EXISTS trg_analytics_check_ins ON activity_check_ins;
CREATE TRIGGER trg_analytics_check_ins
    AFTER INSERT OR UPDATE OR DELETE ON activity_check_ins
    FOR EACH STATEMENT EXECUTE FUNCTION notify_analytics_change();

DROP TRIGGER IF EXISTS trg_analytics_feedback ON activity_feedback;
CREATE TRIGGER trg_analytics_feedback
    AFTER INSERT OR UPDATE OR DELETE ON activity_feedback
    FOR EACH STATEMENT EXECUTE FUNCTION notify_analytics_change();

-- @legacy-migration V14__message_stream.sql
-- 站内消息实时推送：新消息插入时通知在线用户。
-- 行级触发器，因为每条消息的收件人不同；payload 只带 id 和收件人，正文仍从库里取。

CREATE OR REPLACE FUNCTION notify_user_message() RETURNS trigger AS $$
BEGIN
    IF NEW.recipient_account_id IS NULL THEN
        RETURN NEW;
    END IF;
    PERFORM pg_notify('user_messages', json_build_object(
        'id', NEW.id,
        'to', NEW.recipient_account_id
    )::text);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_user_messages ON messages;
CREATE TRIGGER trg_user_messages
    AFTER INSERT ON messages
    FOR EACH ROW EXECUTE FUNCTION notify_user_message();

-- @legacy-migration V15__activity_behavior.sql
CREATE TABLE behavior_events (
    account_id varchar(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    event_id uuid NOT NULL,
    activity_id varchar(32) NOT NULL,
    event_type varchar(20) NOT NULL,
    category varchar(20) NOT NULL,
    duration_ms integer NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id, event_id)
);
CREATE TABLE user_interest_features (
    account_id varchar(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    category varchar(20) NOT NULL,
    views bigint NOT NULL,
    dwell_ms bigint NOT NULL,
    share_clicks bigint NOT NULL,
    score bigint NOT NULL,
    PRIMARY KEY (account_id, category)
);
CREATE TABLE daily_activity_recommendations (
    account_id varchar(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    activity_id varchar(32) NOT NULL,
    recommendation_date date NOT NULL,
    score bigint NOT NULL,
    PRIMARY KEY (account_id, activity_id, recommendation_date)
);

-- @legacy-migration V16__activity_reactions.sql
CREATE TABLE activity_reactions (
    account_id varchar(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    activity_id varchar(32) NOT NULL REFERENCES activities(id) ON DELETE CASCADE,
    kind varchar(10) NOT NULL CHECK (kind IN ('like', 'favorite')),
    category varchar(20) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id, activity_id, kind)
);

CREATE INDEX ix_activity_reactions_activity_kind ON activity_reactions(activity_id, kind);

-- @legacy-migration V17__flink_interest_windows.sql
ALTER TABLE behavior_events ADD COLUMN published_to_stream_at timestamptz;
CREATE INDEX ix_behavior_events_unpublished
    ON behavior_events (occurred_at, account_id, event_id)
    WHERE published_to_stream_at IS NULL;

CREATE TABLE flink_interest_windows (
    account_id varchar(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    category varchar(20) NOT NULL,
    window_start timestamp NOT NULL,
    view_count bigint NOT NULL,
    dwell_ms bigint NOT NULL,
    share_clicks bigint NOT NULL,
    score bigint NOT NULL,
    PRIMARY KEY (account_id, category, window_start)
);

-- @legacy-migration V18__class_chat.sql
CREATE TABLE class_chat_messages (
    class_id VARCHAR(32) NOT NULL REFERENCES classes(id) ON DELETE CASCADE,
    sequence BIGINT NOT NULL,
    sender_id VARCHAR(32) NOT NULL REFERENCES accounts(id),
    client_message_id VARCHAR(64) NOT NULL,
    body VARCHAR(1000) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (class_id, sequence),
    UNIQUE (class_id, sender_id, client_message_id)
);

-- @legacy-migration V19__class_chat_notifications.sql
-- PostgreSQL delivers the class ID to every listening app node after commit.
CREATE FUNCTION notify_class_chat_changed() RETURNS trigger AS $$
BEGIN
    PERFORM pg_notify('class_chat_changed', NEW.class_id);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_class_chat_changed
    AFTER INSERT ON class_chat_messages
    FOR EACH ROW EXECUTE FUNCTION notify_class_chat_changed();
