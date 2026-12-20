-- Email verification-code login and account binding.

ALTER TABLE account_login_methods
    DROP CONSTRAINT IF EXISTS account_login_methods_provider_check;

ALTER TABLE account_login_methods
    ADD CONSTRAINT account_login_methods_provider_check
    CHECK (provider IN ('phone','wechat','email'));

CREATE TABLE IF NOT EXISTS email_login_challenges (
    id VARCHAR(32) PRIMARY KEY,
    account_id VARCHAR(32) NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    email VARCHAR(255) NOT NULL,
    binding_session_hash VARCHAR(128),
    code_hash VARCHAR(64) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_email_login_challenges_expiry
    ON email_login_challenges(expires_at);

CREATE INDEX IF NOT EXISTS ix_email_login_challenges_account
    ON email_login_challenges(account_id);
