CREATE TABLE audit_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    occurred_at timestamptz NOT NULL DEFAULT now(),
    actor_id uuid REFERENCES app_user(id),
    entity_type varchar(64) NOT NULL CHECK (btrim(entity_type) <> ''),
    entity_id uuid NOT NULL,
    action varchar(80) NOT NULL CHECK (btrim(action) <> ''),
    correlation_id varchar(64) NOT NULL CHECK (correlation_id ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$'),
    payload_json jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(payload_json) = 'object')
);

CREATE INDEX audit_event_entity_idx ON audit_event(entity_type, entity_id, occurred_at DESC);
CREATE INDEX audit_event_occurred_idx ON audit_event(occurred_at);

CREATE TABLE idempotency_record (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id uuid NOT NULL REFERENCES app_user(id),
    operation varchar(64) NOT NULL CHECK (btrim(operation) <> ''),
    idempotency_key varchar(128) NOT NULL CHECK (btrim(idempotency_key) <> ''),
    request_hash varchar(64) NOT NULL CHECK (request_hash ~ '^[a-f0-9]{64}$'),
    state varchar(16) NOT NULL CHECK (state IN ('IN_PROGRESS', 'COMPLETED')),
    result_reference uuid,
    result_status smallint CHECK (result_status BETWEEN 200 AND 599),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    CHECK ((state = 'COMPLETED' AND result_status IS NOT NULL)
        OR (state = 'IN_PROGRESS' AND result_status IS NULL AND result_reference IS NULL)),
    UNIQUE (actor_id, operation, idempotency_key)
);

CREATE INDEX idempotency_record_expiry_idx ON idempotency_record(expires_at);

CREATE TABLE outbox_message (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    dedupe_key varchar(160) NOT NULL UNIQUE CHECK (btrim(dedupe_key) <> ''),
    message_type varchar(64) NOT NULL CHECK (btrim(message_type) <> ''),
    payload_json jsonb NOT NULL CHECK (jsonb_typeof(payload_json) = 'object'),
    state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING', 'CLAIMED', 'SENT', 'DEAD')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    available_at timestamptz NOT NULL DEFAULT now(),
    claim_token uuid,
    lease_until timestamptz,
    delivered_at timestamptz,
    last_error text,
    CHECK ((state = 'CLAIMED' AND claim_token IS NOT NULL AND lease_until IS NOT NULL)
        OR (state <> 'CLAIMED' AND claim_token IS NULL AND lease_until IS NULL)),
    CHECK ((state = 'SENT') = (delivered_at IS NOT NULL))
);

CREATE INDEX outbox_message_available_idx ON outbox_message(state, available_at);
CREATE INDEX outbox_message_lease_idx ON outbox_message(lease_until) WHERE state = 'CLAIMED';
