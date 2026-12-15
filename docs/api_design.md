# REST API design

## Account lifecycle API

All paths below follow /api/v1. Send JSON with Content-Type application/json. Only the listed fields are accepted. Never place a password or link credential in a query string.

| Method and path | Inputs and outcome |
|---|---|
| GET /auth/policy | Public flags for signup, verification, review, recovery and local capture |
| POST /auth/register | firstName, lastName, email, departmentId (required UUID), password, confirmPassword. Returns the policy outcome even for duplicates |
| POST /auth/verify-email | token. Returns APPROVED or PENDING |
| POST /auth/resend-verification, /auth/forgot-password | email. Generic 204 with delivery configured |
| POST /auth/reset-password | token, password, confirmPassword. Returns 204 and ends all sessions |
| POST /auth/browser/login?remember=true | email, password. Returns accessToken and sets HttpOnly cookie |
| POST /auth/browser/refresh | Rotates the cookie and returns accessToken. No cookie gives 204 |
| POST /auth/browser/logout | Revokes the cookie session and clears the cookie |
| GET /auth/sessions | Bearer required. Returns id, current, createdAt and expiresAt for each active session |
| DELETE /auth/sessions/{id}, POST /auth/logout-all | Bearer required. End one owned session or all sessions |
| PATCH /users/me | Bearer required. firstName and lastName only. Refresh /auth/me after 204 |
| GET /admin/users | Identity administrator. q searches name and email. status accepts VERIFY, PENDING, REJECTED, ACTIVE or DISABLED |
| POST /admin/users/{id}/review | Identity administrator. Send approve as a boolean. A pending account can be approved or rejected |
| DELETE /admin/users/{id}/sessions | Identity administrator. End target sessions |

Browser cookie operations require the X-FlowForge-Browser header set to 1 and same-origin requests. Existing JSON login and refresh are available for API scripts.

Example registration body with placeholders

```json
{"firstName":"Asha","lastName":"Rao","email":"asha@example.invalid","departmentId":"<eligible-uuid>","password":"<chosen passphrase>","confirmPassword":"<chosen passphrase>"}
```

With verification enabled, HTTP 200 returns `{"status":"VERIFY"}`. Send `{"token":"<fragment from email>"}` to /auth/verify-email. Approval-enabled workspaces return `{"status":"PENDING"}`. An identity administrator sends `{"approve":true}` to the review endpoint. Login returns 401 for invalid credentials. A correct password on a waiting account gives 403 with ACCOUNT_VERIFY or ACCOUNT_PENDING. Invalid or expired links give 400. Rate limits return 429.

The base path is `/api/v1`. Requests and responses use JSON, UUID identifiers, ISO-8601 UTC timestamps, and RFC 9457-compatible errors. Protected operations require authentication and server-side authorization. Purchase submission and decision commands require `Idempotency-Key`.

## Authentication

M3 uses local Spring Security authentication. Login and refresh return an access JWT and an opaque refresh credential. Send the JWT in `Authorization: Bearer ...` and submit the refresh credential in JSON. Administration requires `IDENTITY_ADMIN`. Swagger documents bearer authentication in the development profiles. See [authentication design](authentication_design.md).

## Endpoint catalogue

| Method | Path | Role | Purpose |
|---|---|---|---|
| POST | `/auth/login` | Public | Authenticate with email and password |
| POST | `/auth/refresh` | Refresh credential | Consume refresh token and return a new pair |
| POST | `/auth/logout` | Authenticated | Revoke the current session (204) |
| GET | `/auth/me` | Authenticated | Read own public identity fields and roles |
| POST | `/auth/change-password` | Authenticated | Change own password and revoke all sessions (204) |
| POST | `/admin/users` | Identity administrator | Create a business account (201) |
| GET | `/admin/users`, `/admin/users/{id}` | Identity administrator | List or retrieve accounts |
| PUT | `/admin/users/{id}/roles` | Identity administrator | Replace business roles and revoke existing sessions on change |
| PATCH | `/admin/users/{id}/status` | Identity administrator | Set enabled state and revoke existing sessions on change |
| GET/POST | `/workflows` | Workflow admin | List/create definitions |
| GET | `/workflows/published-definitions` | Workflow admin/auditor | Discover published workflows without reading drafts |
| GET/PATCH | `/workflows/{id}` | Workflow admin | Read/update draft |
| POST | `/workflows/{id}/drafts` | Workflow admin | Open a draft with ordered stages |
| POST | `/workflows/{id}/validate` | Workflow admin | Validate rules/stages |
| POST | `/workflows/{id}/publish` | Workflow admin | Publish immutable version |
| GET | `/workflows/{id}/versions` | Admin/auditor | List versions |
| GET | `/workflows/{id}/versions/{versionId}` | Workflow admin/auditor | Read a published version |
| POST | `/workflows/{id}/versions/{versionId}/preview` | Workflow admin | Evaluate a published version without creating a request |
| PATCH | `/workflows/{id}/status` | Workflow admin | Retire the definition for future submissions |
| POST | `/requests` | Requester | Submit request |
| POST | `/requests/drafts` | Requester | Create a draft purchase |
| PATCH | `/requests/{id}` | Request owner | Replace the draft payload at `expectedVersion` |
| POST | `/requests/{id}/submissions` | Request owner | Submit a draft at `expectedVersion` |
| POST | `/requests/{id}/resubmissions` | Request owner | Submit a corrected payload using the pinned workflow version |
| GET | `/requests/{id}`, `/requests/{id}/status` | Owner/active approver/auditor | Read authorized detail or status |
| GET | `/requests/{id}/revisions`, `/requests/{id}/timeline` | Owner/active approver/auditor | Read immutable revisions, task history, and audit events |
| GET | `/requests` | Role-filtered | List authorized requests, optionally filtered by `status` |
| GET | `/tasks` | Approver | List assigned open tasks. `history=true` lists the approver's own decisions under current stage roles. |
| GET | `/tasks/{id}` | Assigned approver with matching role | Read own task and decision |
| POST | `/tasks/{id}/decisions` | Assigned approver | Approve/reject/return |
| GET | `/notifications`, `/notifications/unread-count` | Authenticated recipient | List own notifications and count unread |
| GET | `/notifications/{id}` | Recipient | Read one owned notification |
| PATCH | `/notifications/{id}/read` | Recipient | Mark one notification read |
| POST | `/notifications/read-all` | Recipient | Mark currently unread notifications read |
| GET | `/admin/outbox/{id}` | Identity administrator | Read processing state, attempts, and sanitized error code |
| POST | `/admin/outbox/{id}/retry` | Identity administrator | Requeue a terminal event |
| GET | `/reports/summary` or `/reports/operations` | Requester, approver, workflow admin, auditor | Scoped operational counts and rates |
| GET | `/reports/request-trends`, `/reports/approval-duration` | Same reporting scope | Daily cohorts and elapsed statistics |
| GET | `/reports/stage-performance`, `/reports/sla-compliance`, `/reports/bottlenecks` | Same reporting scope | Stage metrics, eligible SLA outcomes, and stage ranking |
| GET | `/reports/workflow-versions`, `/reports/notifications` | Same reporting scope | Version-level durations and scoped notification counts |
| GET | `/evaluation/historical-baselines` | Workflow admin/auditor | Read historical BPI aggregates with provenance |
| GET/POST | `/evaluation/measurements` | Workflow admin, auditors can read | Read or record source-referenced experiment observations |
| GET | `/evaluation/comparison` | Workflow admin/auditor | Summarize compatible controlled manual and FlowForge pairs |
| POST | `/evaluation/cost-benefit/calculate` | Workflow admin/auditor | Evaluate caller-supplied financial inputs |

## Workflow draft and publication

```json
{
  "expectedDraftVersion": 3,
  "stages": [
    {"sequence": 1, "name": "Manager review", "assigneeRole": "MANAGER", "slaHours": 48, "when":{"operator":"ALWAYS"}},
    {"sequence": 2, "name": "Finance review", "assigneeRole": "FINANCE", "slaHours": 72,
     "when":{"field":"amount","operator":"GTE","value":10000}}
  ]
}
```

Send this body to create or replace a draft. Send only `expectedDraftVersion` to validate, publish or retire. The initial definition has draft version 0. Each persisted change increments the draft version. A stale mutation returns 409. Publication validates stage order, stage conditions, required Manager coverage and role existence, then returns `workflowVersionId`, `versionNumber`, `publishedAt`, and checksum. Publication closes the draft and makes the new version active. A later publication can reactivate a retired definition.

Preview accepts `{"amount":10000.00,"currency":"INR","purpose":"Equipment"}`. It returns the ordered stages and selection trace for that version. Conditions support `ALWAYS` and six numeric comparisons on `amount` (`EQ`, `NE`, `GT`, `GTE`, `LT`, `LTE`). Purchase amounts must be JSON numbers greater than zero, below 100000000000000000 and have at most two decimal places.

## Example request submission

```http
POST /api/v1/requests
Idempotency-Key: 8f4e...client-generated
Content-Type: application/json
```

```json
{"workflowCode":"PURCHASE","requestType":"PURCHASE","payload":{"amount":1250.00,"currency":"INR","purpose":"Laptop replacement"}}
```

The service resolves the currently active published version atomically; the client does not select a version. Response `201 Created`: `requestId`, `publicReference`, `status`, pinned `workflowVersionId`, `currentTaskId`, `createdAt`. Idempotent retry returns the same resource. Key reuse with a different body returns 409.

Create a draft using the same JSON at `POST /requests/drafts`. A draft starts with `version: 0` and has no pinned workflow. Use `{"expectedVersion":0,"payload":{...}}` to edit and `{"expectedVersion":1}` to submit the updated draft. Draft submission returns 200. Request detail returns a `request` header and its current `payload`. Timeline contains independently paginated `tasks` and `events`; revisions are ordered by revision number. Request, revision, timeline and workflow lists accept zero-based `page` and `size` from 1 through 100.

Submission preassigns all selected stages. Eligible assignees are enabled users with the stage role and `APPROVER`, excluding the requester. For role-only stages, selection follows email then ID. If no eligible assignee exists, the command returns 409 and all its writes roll back. Only the first task opens, and any configured SLA starts at activation.

## Example decision

```json
{"decision":"APPROVE","comment":"Budget checked"}
```

Returns `decisionId`, `requestId`, `taskId`, `revision`, the updated request `status`, and `nextTaskId` when the next stage opens. `REJECT` requires a reason. `RETURN_FOR_CORRECTION` requires requester-facing instructions and retains the original policy version. Comments can contain up to 2,000 characters. The assigned approver can retrieve their decision from the task detail.

Submission, resubmission, and decisions require `Idempotency-Key` and replay the original response for the same actor, operation, key and input. Resubmission accepts `{"expectedRevision":1,"payload":{...}}` in `RETURNED_FOR_CORRECTION`. The corrected payload is evaluated against the pinned policy. It creates a new route revision, preserves prior tasks and decisions, and restarts at the first stage. Decisions act on the open task of the current revision. An assigned approver receives 409 for a waiting or obsolete task or a terminal request.

## Reporting and evaluation

Reports accept `startDate`, `endDate`, `workflow` (code), `workflowVersion` (UUID), `status`, and `stage` (UUID). The default is 30 UTC days ending tomorrow, and the maximum range is 366 days. Dates select a cohort by original submission time, or creation time for drafts. The request status and overdue metrics reflect current state. Approval percentages use terminal requests, and completion and correction percentages use submitted requests. Missing denominators return null. See the [KPI definitions](kpi_definitions.md).

Measurement ingestion records `experimentId`, `scenarioId`, optional `pairKey`, `evidenceClass`, optional `workflowVersionId`, `requestType`, `approvalLevels`, `source`, and the available measurements. Measurement fields are `elapsedSeconds`, `activeHandlingMinutes`, `manualFollowups`, `routingCorrect`, `dataEntryErrors`, `slaCompliant`, `auditCompletenessPercent`, and `userFeedbackRating`. Controlled measurements require a pair key and published policy version. Reads require `experimentId` and can filter by evidence class. Comparisons use `experimentId` and return controlled paired differences by scenario and policy.

The calculator accepts `currency` (`INR`), optional `scenario` and `evidenceClass`, `monthlyRequests`, `manualActiveMinutes`, `automatedActiveMinutes`, `hourlyEmployeeCost`, `monthlyOperatingCost`, `monthlyMaintenanceCost`, `implementationCost`, and `utilizationPercent`. The response includes the inputs and their evidence label, net and gross productivity value, cost, ROI and payback state. Missing inputs return `INCOMPLETE_INPUTS` with the missing field names. The calculator preserves negative results and represents undefined ROI and unavailable payback explicitly.

## Pagination and errors

Notifications are ordered newest first and support `unread=true`, `page`, and `size`. A notice includes request/task links only while the recipient has request visibility. Recipient ownership governs reads and mutations. Operator outbox status omits event payloads.

Cursor or bounded page pagination; maximum page size 100. Filter allowlist only. Errors include stable code and correlation ID; never expose SQL or stack traces. 401/403/404/409/422/429 statuses have consistent meanings. API schema is published via Springdoc OpenAPI after implementation and verified in CI.

## M3 request examples

Set request `Content-Type: application/json`. The values in angle brackets stand for credentials generated at setup.

| Operation | JSON body or parameters |
| --- | --- |
| Login | `{"email":"requester@example.invalid","password":"<demo password>"}` |
| Refresh | `{"refreshToken":"<latest opaque token>"}` |
| Change password | `{"currentPassword":"<current>","newPassword":"<new>"}` |
| Create user | `{"email":"employee@example.invalid","displayName":"Employee","password":"<initial password>","roles":["REQUESTER"]}` |
| List users | `?page=0&size=20` (zero-based, maximum 100, ordered by email) |
| Replace roles | `{"roles":["APPROVER","MANAGER"]}` |
| Disable | `{"enabled":false}` |

Login and refresh return `tokenType`, `accessToken`, `accessExpiresAt`, `refreshToken` and `refreshExpiresAt` with no-store. Invalid credentials return a generic 401. Request validation errors are 400, duplicate normalized email is 409, missing accounts are 404, and exceeding the login rate cap returns 429. Authorization failures use the existing Problem Details envelope with a correlation ID.

## Department API

Paths below follow /api/v1. The public, rate-limited GET /auth/registration/departments returns an array of id, code and name for active listed departments, or an empty array when closed. Choose one id for POST /auth/register. Invalid selections fail validation. Unknown role fields are rejected.

| Method and path | Contract |
| --- | --- |
| GET /departments/options?activeOnly=true | Minimal choices for identity administrators, workflow administrators and auditors |
| GET /departments?q=&page=0&size=20 | Search by name or code. Maximum size 100 |
| POST /departments | JSON code, name, description and registrationAllowed |
| GET or PUT /departments/{id} | Read details or replace editable fields using the creation body with unchanged code |
| PATCH /departments/{id}/status | JSON {"active":false} to retire or true to restore |
| GET /departments/{id}/members?page=0&size=20 | Current membership |
| PUT /admin/users/{id}/department | JSON {"departmentId":"<uuid>"} assigns or transfers an approved account |
| GET /admin/assignments?page=0 | List blocked assignments |
| POST /admin/assignments/{task}/recover | Resolve eligible replacement under the original constraints |

All rows after options require IDENTITY_ADMIN. The users list and operational reports accept a departmentId query UUID. The former filters current account data and the latter filters the request snapshot. Workflow stages accept scope and require departmentId only for SPECIFIC_DEPARTMENT. See [routing examples](departments.md).

## Request selection and organization readiness

All paths use /api/v1.

| Endpoint | Access and behavior |
| --- | --- |
| GET /requests/types | REQUESTER. Returns code, name, departmentRequired and version. The code is a stable option value. The employee sees the display name. |
| POST /requests/preview | REQUESTER. Accepts workflowCode, payload with amount, currency and purpose, and optional correctionId. Returns versionId and ordered stages with name, role, scope, slaSeconds and available. No assignee details. |
| POST /requests and POST /requests/{id}/submissions | The web client includes previewVersionId. A changed version returns 409 PREVIEW_CHANGED. Legacy clients may omit it and receive the current evaluated route. Idempotency-Key remains required. |
| GET /requests and GET /requests/{id} | Request headers include workflowName, versionNumber and original submittedAt. Draft headers may lack publication and submission fields. |
| GET /tasks | Task rows include purpose, amount, departmentName and the revision submission time within existing access controls. |
| GET /admin/readiness | IDENTITY_ADMIN. Returns department coverage, workflow gaps, unassigned, pending, blocked, incompleteApprovers and intakeOpen. |
| GET /admin/users | Additional exact role, verification (VERIFIED or UNVERIFIED) and membership (APPROVED, REQUESTED or UNASSIGNED) filters combine with q, status and departmentId. |

The active published purchase definitions are the request types. Explicit selection is required even when one type is available. An unconditional same-department step requires current active membership. Conditional scopes are evaluated using the amount. Specific-department scope constrains the approver. It imposes no additional requester restriction. The stored policy has no separate requester allowlist. Keep names distinct for employees. Missing candidates appear as unavailable preview steps. A correction preview requires ownership and returned status and resolves the original version and snapshot independently of the supplied code.
