CREATE TABLE approval_request (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    public_reference varchar(64) NOT NULL UNIQUE CHECK (btrim(public_reference) <> ''),
    requester_id uuid NOT NULL REFERENCES app_user(id),
    workflow_version_id uuid NOT NULL REFERENCES workflow_version(id),
    request_type varchar(32) NOT NULL CHECK (request_type = 'PURCHASE'),
    status varchar(32) NOT NULL CHECK (status IN (
        'PENDING_APPROVAL', 'RETURNED_FOR_CORRECTION', 'APPROVED', 'REJECTED')),
    current_revision_no integer NOT NULL CHECK (current_revision_no > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now() CHECK (updated_at >= created_at),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE (id, workflow_version_id)
);

CREATE FUNCTION require_published_policy() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM flowforge.workflow_version WHERE id = NEW.workflow_version_id AND published_at IS NOT NULL
    ) THEN
        RAISE EXCEPTION 'Requests require a published workflow version' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER require_published_policy
BEFORE INSERT ON approval_request
FOR EACH ROW EXECUTE FUNCTION require_published_policy();

CREATE INDEX approval_request_requester_idx ON approval_request(requester_id, created_at DESC);
CREATE INDEX approval_request_status_idx ON approval_request(status, updated_at);
CREATE INDEX approval_request_workflow_idx ON approval_request(workflow_version_id, created_at);

CREATE TABLE approval_request_revision (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    request_id uuid NOT NULL,
    revision_no integer NOT NULL CHECK (revision_no > 0),
    workflow_version_id uuid NOT NULL,
    submitted_by uuid NOT NULL REFERENCES app_user(id),
    submitted_at timestamptz NOT NULL DEFAULT now(),
    amount numeric NOT NULL CHECK (amount > 0 AND amount < 100000000000000000 AND scale(amount) <= 2),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    payload_json jsonb NOT NULL CHECK (jsonb_typeof(payload_json) = 'object'),
    route_snapshot_json jsonb NOT NULL CHECK (
        jsonb_typeof(route_snapshot_json) = 'array' AND route_snapshot_json <> '[]'::jsonb),
    decision_trace_json jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(decision_trace_json) = 'object'),
    FOREIGN KEY (request_id, workflow_version_id) REFERENCES approval_request(id, workflow_version_id),
    UNIQUE (request_id, revision_no),
    UNIQUE (request_id, revision_no, workflow_version_id)
);

ALTER TABLE approval_request ADD CONSTRAINT approval_request_current_revision_fk
    FOREIGN KEY (id, current_revision_no) REFERENCES approval_request_revision(request_id, revision_no)
    DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE approval_task (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    request_id uuid NOT NULL,
    revision_no integer NOT NULL,
    workflow_version_id uuid NOT NULL,
    workflow_stage_id uuid NOT NULL,
    assignee_id uuid NOT NULL REFERENCES app_user(id),
    status varchar(16) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'COMPLETED')),
    due_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    completed_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CHECK ((status = 'OPEN') = (completed_at IS NULL)),
    CHECK (completed_at >= created_at),
    CHECK (due_at >= created_at),
    FOREIGN KEY (request_id, revision_no, workflow_version_id)
        REFERENCES approval_request_revision(request_id, revision_no, workflow_version_id),
    FOREIGN KEY (workflow_stage_id, workflow_version_id) REFERENCES workflow_stage(id, workflow_version_id),
    UNIQUE (request_id, revision_no, workflow_stage_id)
);

CREATE UNIQUE INDEX approval_task_one_open_idx ON approval_task(request_id) WHERE status = 'OPEN';
CREATE INDEX approval_task_assignee_idx ON approval_task(assignee_id, status, due_at);
CREATE INDEX approval_task_request_history_idx ON approval_task(request_id, created_at);
CREATE INDEX approval_task_open_due_idx ON approval_task(due_at) WHERE status = 'OPEN' AND due_at IS NOT NULL;

CREATE FUNCTION keep_completed_task() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'COMPLETED' THEN
        RAISE EXCEPTION 'Completed approval tasks are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER keep_completed_task
BEFORE UPDATE ON approval_task
FOR EACH ROW EXECUTE FUNCTION keep_completed_task();

CREATE TABLE approval_decision (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL UNIQUE REFERENCES approval_task(id),
    actor_id uuid NOT NULL REFERENCES app_user(id),
    decision varchar(32) NOT NULL CHECK (decision IN ('APPROVE', 'REJECT', 'RETURN_FOR_CORRECTION')),
    comment text,
    decided_at timestamptz NOT NULL DEFAULT now(),
    CHECK (decision = 'APPROVE' OR (comment IS NOT NULL AND btrim(comment) <> ''))
);
