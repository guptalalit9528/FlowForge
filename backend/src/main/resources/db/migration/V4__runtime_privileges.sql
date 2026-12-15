-- Runtime is a non-owner member of the separately provisioned group role.
GRANT USAGE ON SCHEMA flowforge TO flowforge_runtime;
GRANT SELECT, INSERT ON app_user, app_role, user_role, workflow_definition, workflow_version,
    workflow_stage, approval_request, approval_request_revision, approval_task, approval_decision,
    audit_event, idempotency_record, outbox_message TO flowforge_runtime;

GRANT UPDATE (email, password_hash, display_name, enabled, version) ON app_user TO flowforge_runtime;
GRANT DELETE ON user_role TO flowforge_runtime;
GRANT UPDATE (name, status, draft_json, version) ON workflow_definition TO flowforge_runtime;
GRANT UPDATE (published_at, published_by) ON workflow_version TO flowforge_runtime;
GRANT UPDATE (status, current_revision_no, updated_at, version) ON approval_request TO flowforge_runtime;
GRANT UPDATE (assignee_id, status, due_at, completed_at, version) ON approval_task TO flowforge_runtime;
GRANT UPDATE (state, result_reference, result_status) ON idempotency_record TO flowforge_runtime;
GRANT UPDATE (state, attempts, available_at, claim_token, lease_until, delivered_at, last_error)
    ON outbox_message TO flowforge_runtime;
