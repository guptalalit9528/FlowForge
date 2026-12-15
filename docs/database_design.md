# Database design

## V9 account lifecycle

V9__account_lifecycle.sql extends app_user with first_name, last_name, verified_at, registration_state and approval_required. Existing users retain enabled state and approval eligibility without fabricated verification dates. The normalized email uniqueness constraint and an enabled-state check guard writes. The review queue is indexed. account_link references app_user with one row per user and purpose, unique digest and indexed expiry. The runtime role gets select, insert and delete for the link table and restricted update grants for profile fields. Existing business records, auth_session and refresh_credential stay in place. Migration and runtime principals remain separate.

PostgreSQL is the system of record. Use UUID primary keys, UTC `timestamptz`, `jsonb` for versioned request payload and rule configuration, foreign keys, check constraints, and Flyway migrations. Keep request/event history queryable and normalized; JSON is only for user-defined business fields and immutable policy snapshots.

## M2 implementation decisions

- One database is the single-tenant boundary. Workflow codes are unique within that database.
- Author the workflow draft on the definition. To publish, create the version and its stage rows in the same transaction, then set its publication timestamp and actor. Database triggers freeze its policy and stage membership at publication. Request insertion requires a published version.
- The runtime login inherits explicit grants from a non-owner `flowforge_runtime` role. The Flyway login owns the schema. The runtime login cannot modify the schema or read Flyway history. Its grants permit inserts and reads for revisions, decisions and audit events.
- The request header pins one policy and references the current immutable revision with a deferred foreign key. Submission or resubmission inserts the revision and updates the header in the same transaction. A revision includes its payload, route snapshot, explanation, exact amount, and three-letter currency code. Java uses `BigDecimal`. The demo policy uses INR. New revisions cannot change the pinned version.
- A task references both a revision of its request and a stage from the same workflow version. The sequential release allows one task per stage per revision and at most one open task per request. Each task accepts at most one decision. Completed and skipped tasks are immutable.
- The `demo` profile adds a repeatable migration for the synthetic policy solely on the dedicated `flowforge_demo` database. Normal schema migrations and runtime roles remain the same.

## Entities

V5 adds `auth_session` and `refresh_credential`. V6 expands the existing purchase, task, and command tables for the lifecycle. V1–V5 and the original repeatable demo migration are preserved.

| Table | Important columns / constraints |
|---|---|
| `app_user` | `id`, unique normalized `email`, `password_hash`, `display_name`, `enabled`, `created_at`, `version` |
| `app_role` | `id`, unique `code` |
| `user_role` | PK `(user_id, role_id)`, FKs |
| `auth_session` | UUID `id`, FK `user_id`, `created_at`, absolute `expires_at`, nullable `revoked_at` |
| `refresh_credential` | SHA-256 `token_hash` PK, FK `session_id`, `issued_at`, nullable `consumed_at`; one unconsumed credential per session |
| `workflow_definition` | `id`, unique `code`, `name`, `status`, `draft_json`, `created_by`, `version` |
| `workflow_version` | `id`, FK definition, unique `(workflow_definition_id, version_number)`, immutable `policy_json`, `published_at`, `published_by`, `checksum` |
| `workflow_stage` | `id`, FK version, unique `(workflow_version_id, sequence_no)`, `name`, `assignment_role_id`, `assignment_user_id` nullable, `sla_duration_seconds`, `config_json` |
| `approval_request` | `id`, unique `public_reference`, `requester_id`, pinned `workflow_version_id`, `request_type`, `status`, `current_revision_no`, `draft_workflow_code` and `draft_payload` for drafts, `completed_at` for terminal states, optimistic `version` |
| `approval_request_revision` | `id`, unique `(request_id, revision_no)`, same pinned `workflow_version_id`, submission actor/time, exact `amount` and `currency`, `payload_json`, `route_snapshot_json`, `decision_trace_json` |
| `approval_task` | `id`, FKs to request revision and stage, `assignee_id`, `status`, `activated_at`, `due_at`, timestamps, optimistic `version`. Unique `(request_id, revision_no, workflow_stage_id)`. |
| `approval_decision` | `id`, FK task, `actor_id`, `decision`, `comment`, `decided_at`, unique `(task_id)` for one decision per task |
| `audit_event` | `id`, `occurred_at`, `actor_id` nullable for system, `entity_type`, `entity_id`, `action`, `correlation_id`, `payload_json`; application role has INSERT/SELECT, no UPDATE/DELETE |
| `idempotency_record` | `id`, actor, operation, key, request hash, state, result reference/status/JSON, created/expiry; unique `(actor_id, operation, key)` |
| `outbox_message` | `id`, unique `dedupe_key`, type, payload, state, attempts, `available_at`, lease fields, delivered/error metadata |
| `approval_delegation` (later) | delegator, delegate, scope, start/end, enabled, audit metadata |

## Entity relationship diagram

```mermaid
erDiagram
  APP_USER ||--o{ USER_ROLE : has
  APP_ROLE ||--o{ USER_ROLE : grants
  WORKFLOW_DEFINITION ||--o{ WORKFLOW_VERSION : versions
  WORKFLOW_VERSION ||--o{ WORKFLOW_STAGE : contains
  APP_USER ||--o{ APPROVAL_REQUEST : submits
  WORKFLOW_VERSION ||--o{ APPROVAL_REQUEST : pinned_by
  APPROVAL_REQUEST ||--|{ APPROVAL_REQUEST_REVISION : snapshots
  APPROVAL_REQUEST_REVISION ||--o{ APPROVAL_TASK : creates
  WORKFLOW_STAGE ||--o{ APPROVAL_TASK : instantiates
  APP_USER ||--o{ APPROVAL_TASK : assigned_to
  APPROVAL_TASK ||--o| APPROVAL_DECISION : resolved_by
  APP_USER ||--o{ APPROVAL_DECISION : makes
  APP_USER ||--o{ AUDIT_EVENT : performs
  APPROVAL_REQUEST ||--o{ AUDIT_EVENT : records
  APPROVAL_TASK ||--o{ AUDIT_EVENT : records
```

## Indexes and retention

- `approval_request(requester_id, created_at DESC)`, `(status, updated_at)`, `(workflow_version_id, created_at)`.
- `approval_task(assignee_id, status, due_at)`, `(request_id, created_at)`, partial index on open tasks by due date.
- `audit_event(entity_type, entity_id, occurred_at)`, `(occurred_at)`.
- `outbox_message(state, available_at)`; unique `dedupe_key`.
- `idempotency_record(expires_at)` for cleanup; never remove while request result must be reproducible.
- Define retention and archival with the pilot data owner; do not delete audit history without policy approval.

## Migration strategy

Flyway versioned migrations are append-only and reviewed. Start with identity/workflow core, then request/task/audit, then outbox/SLA. Use expand-migrate-contract for incompatible schema changes. Back up before production migrations; validate migrations against a disposable PostgreSQL Testcontainer and deployment snapshot.

## Versioning invariants

Published `workflow_version` and its stages/policy snapshot are immutable. Editing creates a new draft and publication version. A submitted request pins one version ID and stores the evaluated route snapshot. In-flight requests do not silently adopt later rules.

The active version is the highest published version belonging to an active definition. Publication and retirement lock the definition row for update. Initial submission takes a shared lock on that row through commit so activation, retirement, and version resolution have a consistent order. Workflow and purchase draft updates require the expected version.

## Purchase transaction boundaries

Drafts store mutable input on the request header. Initial submission clears the draft fields, pins a published policy, and stores revision 1. The pinned version becomes immutable. Each correction stores a new revision with its own payload, route, trace, and tasks. Revision and decision tables keep insert/read privileges for the runtime login. V6 retains existing revision and decision rows and backfills terminal completion timestamps from the previous update timestamps.

Submission creates one task per selected stage. The first task moves from `WAITING` to `OPEN` and starts its SLA clock. Decisions lock the request, recheck the active revision, assignee and roles, and write one immutable decision. Approval activates the next waiting task or completes the request. Rejection and return mark the remaining waiting tasks `SKIPPED`. If the next stage has no eligible assignee, the decision and its events roll back. Activation, transitions, history, audit, outbox and the idempotency response commit together.

The command key is unique per actor and operation. A concurrent retry waits for the first transaction and replays its saved response. Different command inputs conflict. Failed commands release their reservation through rollback. Automatic expiration cleanup remains deferred.

## Notifications and SLA

V7 adds `notification`, `approval_sla_occurrence`, and `outbox_message.last_attempt_at`. Notification uniqueness is scoped to source outbox event, recipient, and purpose. Notification contents and SLA occurrences are insert-only for the runtime role. The recipient read timestamp is writable through the inbox API.

Workers claim a bounded batch using `FOR UPDATE SKIP LOCKED` and commit fresh claim tokens, lease deadlines, and attempt counters. Each local delivery transaction verifies and locks its current claim, inserts deduplicated notification records and audit events, and marks the message sent. Failures are recorded in a separate transaction using sanitized error codes. Abandoned leases are claimable until the bounded attempt budget is exhausted. Operators can reset terminal messages with an audit entry. In-app delivery is idempotent under reprocessing. External adapters would need a provider idempotency key and could still deliver duplicates around an ambiguous external response.

SLA scanning locks the same request header as decisions, then rechecks that the task is open on the current revision. A unique task-and-kind key records one reminder, one breach and one escalation outcome per task. Audit and outbox entries commit with the occurrence. Escalation sends a reminder to an explicitly configured enabled senior approver and leaves approval assignment unchanged. Missing eligible recipients produce an audit outcome.

## Identity transaction boundaries

Login and refresh acquire the user's row lock before creating or changing session state. Refresh re-reads its credential after acquiring that lock. Rotation consumes the old digest and creates the replacement atomically. Reuse revocation commits with the security audit event even though the HTTP request returns 401. Password, role and enabled-status changes revoke sessions in the same transaction as their audit records. Flyway owns both new tables. Runtime grants allow reads/inserts and updates to the revocation/consumption timestamps, with no delete grant. Separate operator retention jobs should clean expired sessions after the replay-detection window.

## Reporting and experiment storage

Operational views aggregate existing PostgreSQL records and keep date, workflow, version, status and stage filters bound as parameters. PostgreSQL computes percentiles on the selected cohort. Historical baselines come from a read-only CSV resource. V8 adds append-only `experiment_measurement` with an optional policy foreign key and a unique controlled observation per compatible pair and arm. The runtime role has read and insert access. The table starts empty.

## V10 department model

Department codes and normalized names are unique. app_user references requested and approved UUIDs independently. purchase_department is insert-only for the runtime. approval_task stores assignment_scope and required_department_id with a consistency check. department_authorized_task checks current membership and activation. See [migration and backfill](departments.md#data-and-upgrade).

## Request usability release

Schema remains at V10. The type list reads active workflow_definition rows and the highest published version_number. Preview uses the existing policy and assignment tables without writes. Readiness is calculated in a repeatable-read transaction. Request tracking reads the first revision timestamp. Inbox rows use their own revision payload and timestamp. No migration, history rewrite or materialized statistics were needed.
