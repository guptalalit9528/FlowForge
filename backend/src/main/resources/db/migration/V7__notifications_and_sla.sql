ALTER TABLE outbox_message ADD COLUMN last_attempt_at timestamptz;

CREATE TABLE notification (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_id uuid NOT NULL REFERENCES app_user(id),
    source_event_id uuid NOT NULL REFERENCES outbox_message(id),
    request_id uuid NOT NULL REFERENCES approval_request(id),
    task_id uuid REFERENCES approval_task(id),
    purpose varchar(64) NOT NULL,
    title varchar(160) NOT NULL,
    message text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    read_at timestamptz,
    UNIQUE (source_event_id, recipient_id, purpose),
    CHECK (read_at >= created_at)
);
CREATE INDEX notification_inbox_idx ON notification (recipient_id, created_at DESC, id DESC);
CREATE INDEX notification_unread_idx ON notification (recipient_id) WHERE read_at IS NULL;

CREATE TABLE approval_sla_occurrence (
    task_id uuid NOT NULL REFERENCES approval_task(id),
    kind varchar(20) NOT NULL CHECK (kind IN ('REMINDER', 'BREACH', 'ESCALATION')),
    occurred_at timestamptz NOT NULL,
    recipient_id uuid REFERENCES app_user(id),
    PRIMARY KEY (task_id, kind)
);
CREATE INDEX sla_occurrence_time_idx ON approval_sla_occurrence (occurred_at, kind);

GRANT SELECT, INSERT ON notification, approval_sla_occurrence TO flowforge_runtime;
GRANT UPDATE (read_at) ON notification TO flowforge_runtime;
GRANT UPDATE (last_attempt_at) ON outbox_message TO flowforge_runtime;
