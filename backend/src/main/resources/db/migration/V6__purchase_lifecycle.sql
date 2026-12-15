-- Keep drafts in the request aggregate. Submitted history continues to use the existing revision FKs.
ALTER TABLE approval_request
    ALTER COLUMN workflow_version_id DROP NOT NULL,
    ALTER COLUMN current_revision_no DROP NOT NULL,
    ADD COLUMN draft_workflow_code varchar(64) REFERENCES workflow_definition(code),
    ADD COLUMN draft_payload jsonb,
    ADD COLUMN completed_at timestamptz;

UPDATE approval_request
SET completed_at = updated_at
WHERE status IN ('APPROVED', 'REJECTED');

ALTER TABLE approval_request
    DROP CONSTRAINT approval_request_status_check,
    ADD CONSTRAINT approval_request_status_check CHECK (status IN (
        'DRAFT', 'PENDING_APPROVAL', 'RETURNED_FOR_CORRECTION', 'APPROVED', 'REJECTED')),
    ADD CONSTRAINT approval_request_persistence_check CHECK (
        (status = 'DRAFT' AND workflow_version_id IS NULL AND current_revision_no IS NULL
            AND draft_workflow_code IS NOT NULL AND draft_payload IS NOT NULL
            AND jsonb_typeof(draft_payload) = 'object')
        OR (status <> 'DRAFT' AND workflow_version_id IS NOT NULL AND current_revision_no IS NOT NULL
            AND draft_workflow_code IS NULL AND draft_payload IS NULL)),
    ADD CONSTRAINT approval_request_completion_check CHECK (
        (status IN ('APPROVED', 'REJECTED')) = (completed_at IS NOT NULL));

CREATE OR REPLACE FUNCTION require_published_policy() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.workflow_version_id IS NOT NULL
        AND OLD.workflow_version_id IS DISTINCT FROM NEW.workflow_version_id THEN
        RAISE EXCEPTION 'A request cannot change its pinned workflow version' USING ERRCODE = '23514';
    END IF;
    IF NEW.workflow_version_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM flowforge.workflow_version WHERE id = NEW.workflow_version_id AND published_at IS NOT NULL
    ) THEN
        RAISE EXCEPTION 'Requests require a published workflow version' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER require_published_policy ON approval_request;
CREATE TRIGGER require_published_policy
BEFORE INSERT OR UPDATE OF workflow_version_id ON approval_request
FOR EACH ROW EXECUTE FUNCTION require_published_policy();

ALTER TABLE approval_task
    ADD COLUMN activated_at timestamptz,
    DROP CONSTRAINT approval_task_status_check,
    DROP CONSTRAINT approval_task_check,
    ADD CONSTRAINT approval_task_status_check CHECK (status IN ('WAITING', 'OPEN', 'COMPLETED', 'SKIPPED')),
    ADD CONSTRAINT approval_task_completion_check CHECK (
        (status IN ('COMPLETED', 'SKIPPED')) = (completed_at IS NOT NULL)),
    ADD CONSTRAINT approval_task_inactive_check CHECK (
        status NOT IN ('WAITING', 'SKIPPED') OR (due_at IS NULL AND activated_at IS NULL));

CREATE OR REPLACE FUNCTION keep_completed_task() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status IN ('COMPLETED', 'SKIPPED') THEN
        RAISE EXCEPTION 'Completed approval tasks are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

ALTER TABLE idempotency_record ADD COLUMN result_json jsonb CHECK (jsonb_typeof(result_json) = 'object');

GRANT UPDATE (workflow_version_id, draft_workflow_code, draft_payload, completed_at)
    ON approval_request TO flowforge_runtime;
GRANT UPDATE (activated_at) ON approval_task TO flowforge_runtime;
GRANT UPDATE (result_json) ON idempotency_record TO flowforge_runtime;
