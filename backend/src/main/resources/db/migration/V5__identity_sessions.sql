INSERT INTO app_role (code) VALUES
    ('IDENTITY_ADMIN'), ('REQUESTER'), ('APPROVER'), ('WORKFLOW_ADMIN'), ('AUDITOR'),
    ('MANAGER'), ('FINANCE'), ('SENIOR_MANAGEMENT')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE auth_session (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    revoked_at timestamptz CHECK (revoked_at >= created_at)
);

CREATE INDEX auth_session_active_user_idx ON auth_session(user_id) WHERE revoked_at IS NULL;
CREATE INDEX auth_session_expiry_idx ON auth_session(expires_at);

CREATE TABLE refresh_credential (
    token_hash varchar(64) PRIMARY KEY CHECK (token_hash ~ '^[a-f0-9]{64}$'),
    session_id uuid NOT NULL REFERENCES auth_session(id) ON DELETE CASCADE,
    issued_at timestamptz NOT NULL,
    consumed_at timestamptz CHECK (consumed_at >= issued_at)
);

CREATE INDEX refresh_credential_session_idx ON refresh_credential(session_id);
CREATE UNIQUE INDEX refresh_credential_one_current_idx
    ON refresh_credential(session_id) WHERE consumed_at IS NULL;

GRANT SELECT, INSERT ON auth_session, refresh_credential TO flowforge_runtime;
GRANT UPDATE (revoked_at) ON auth_session TO flowforge_runtime;
GRANT UPDATE (consumed_at) ON refresh_credential TO flowforge_runtime;
