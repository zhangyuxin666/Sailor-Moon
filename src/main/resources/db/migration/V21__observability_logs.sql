-- 每次接口请求的操作日志。
CREATE TABLE IF NOT EXISTS operation_logs (
    id BIGSERIAL PRIMARY KEY,
    trace_id VARCHAR(64) NOT NULL,
    organization_id VARCHAR(32),
    account_id VARCHAR(32),
    username VARCHAR(100),
    ip_address VARCHAR(80),
    http_method VARCHAR(12) NOT NULL,
    endpoint VARCHAR(500) NOT NULL,
    query_text VARCHAR(1000),
    action VARCHAR(120) NOT NULL,
    resource_type VARCHAR(80),
    resource_id VARCHAR(80),
    status_code INTEGER NOT NULL,
    success BOOLEAN NOT NULL,
    duration_ms INTEGER NOT NULL,
    user_agent VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX IF NOT EXISTS ix_operation_logs_org_created
    ON operation_logs(organization_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_operation_logs_trace
    ON operation_logs(trace_id);
CREATE INDEX IF NOT EXISTS ix_operation_logs_status
    ON operation_logs(organization_id, status_code, created_at DESC);

-- 统一异常处理器写入的错误日志。
CREATE TABLE IF NOT EXISTS error_logs (
    id BIGSERIAL PRIMARY KEY,
    trace_id VARCHAR(64) NOT NULL,
    organization_id VARCHAR(32),
    account_id VARCHAR(32),
    username VARCHAR(100),
    ip_address VARCHAR(80),
    http_method VARCHAR(12) NOT NULL,
    endpoint VARCHAR(500) NOT NULL,
    status_code INTEGER NOT NULL,
    severity VARCHAR(12) NOT NULL,
    error_code VARCHAR(80) NOT NULL,
    user_message VARCHAR(1000) NOT NULL,
    technical_message TEXT,
    exception_type VARCHAR(300),
    stack_trace TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX IF NOT EXISTS ix_error_logs_org_created
    ON error_logs(organization_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_error_logs_trace
    ON error_logs(trace_id);
CREATE INDEX IF NOT EXISTS ix_error_logs_severity
    ON error_logs(organization_id, severity, created_at DESC);

-- 登录成功和失败都记录，用于审计和识别暴力登录。
CREATE TABLE IF NOT EXISTS login_logs (
    id BIGSERIAL PRIMARY KEY,
    trace_id VARCHAR(64) NOT NULL,
    organization_id VARCHAR(32),
    account_id VARCHAR(32),
    username VARCHAR(100) NOT NULL,
    ip_address VARCHAR(80),
    user_agent VARCHAR(500),
    success BOOLEAN NOT NULL,
    failure_reason VARCHAR(300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX IF NOT EXISTS ix_login_logs_org_created
    ON login_logs(organization_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_login_logs_username_created
    ON login_logs(username, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_login_logs_failed
    ON login_logs(success, created_at DESC);

-- 让已有业务审计记录也能和同一次请求的 trace ID 关联。
ALTER TABLE audit_logs ADD COLUMN IF NOT EXISTS trace_id VARCHAR(64);
CREATE INDEX IF NOT EXISTS ix_audit_trace ON audit_logs(trace_id);
