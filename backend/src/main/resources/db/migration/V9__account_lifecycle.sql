ALTER TABLE app_user
  ADD COLUMN first_name varchar(79),
  ADD COLUMN last_name varchar(79),
  ADD COLUMN verified_at timestamptz,
  ADD COLUMN registration_state varchar(16) NOT NULL DEFAULT 'APPROVED'
    CHECK (registration_state IN ('VERIFY','PENDING','APPROVED','REJECTED')),
  ADD COLUMN approval_required boolean NOT NULL DEFAULT false,
  ADD CONSTRAINT active_only_after_approval CHECK (NOT enabled OR registration_state='APPROVED');

GRANT UPDATE(first_name,last_name,verified_at,registration_state) ON app_user TO flowforge_runtime;
CREATE INDEX registration_queue ON app_user(registration_state,email);

CREATE TABLE account_link (
    user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    purpose varchar(8) NOT NULL CHECK (purpose IN ('VERIFY','RESET')),
    digest varchar(64) NOT NULL UNIQUE CHECK (digest ~ '^[a-f0-9]{64}$'),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY(user_id,purpose)
);
CREATE INDEX account_link_expiry ON account_link(expires_at);
GRANT SELECT, INSERT, DELETE ON account_link TO flowforge_runtime;
