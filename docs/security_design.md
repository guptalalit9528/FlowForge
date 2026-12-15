# Security design

## Trust boundaries

The browser keeps access tokens in memory and rotates a path-scoped HttpOnly refresh cookie on reload. Session and record authorization remain server-side. Public access is limited to explicitly matched endpoints including the account policy and registration, verification, login and recovery forms.

Browser/API clients and SMTP are untrusted boundaries; the Spring application validates all input and PostgreSQL is private to the service network. Only the application database role may access application tables. Runtime secrets are injected by deployment secret mechanisms, not committed.

## Authentication and authorization

- Spring Security permits health/readiness, login, and rotation with a valid refresh credential. Development profiles can also expose documentation. Protected API requests require a valid JWT and a current enabled account and session.
- The single-tenant MVP uses local credentials and a distinct operator-managed identity-administrator role. Enterprise federation, centralized recovery and MFA are pilot decisions. See [ADR 003](adr/003_identity_provider_selection.md) and [authentication design](authentication_design.md).
- Password updates, role changes and account deactivation revoke all affected sessions. Authenticated users get their current PostgreSQL authorities on each request.
- Enforce role and record-level authorization: requesters see their own requests, approvers act only on assigned open tasks, workflow admins publish policy, auditors read authorized history.
- Check authorization in application services as well as endpoint rules for critical operations.
- Request reads use the same record filter for detail and lists. The owner with `REQUESTER`, the active assignee with `APPROVER` and the stage role, and the tenant auditor have request access. An assigned approver retains access to their own task and decision while holding the required roles. Unauthorized record reads return 404 where the actor otherwise has endpoint access.
- Purchase mutations lock and recheck the acting account before writing. A decision also locks the request and checks the assigned actor, current revision and open task state. Assignment excludes the requester. The decision path independently rejects self-approval.
- Validate delegation, if later enabled, for scope, time window, and explicit audit.

## Data and application security

- TLS at ingress and protected database connections; encrypt backups and storage according to host capabilities.
- Store minimal personal data. Protect email, comments, request payloads, and audit details with least privilege and retention policy.
- Use allowlisted rule fields/operators; never evaluate submitted Java, SQL, SpEL, or scripts.
- Validate payload schema and size. Avoid mass assignment and direct entity binding.
- Browser cookie endpoints require a same-origin custom header and reject cross-site fetch metadata. Explicit bearer credentials protect business calls. See [transport details](authentication_design.md#transport-and-hardening).
- Registration, resend and recovery use per-operation source buckets and a limit of three requests per address per minute. Shared ingress controls are required across replicas. Unknown and existing addresses get generic recovery responses. Only a correct password reveals waiting status. Account review, password reset and session revocation are audited. Identity operators cannot remove the final operator via REST. Keep link credentials out of logs and screenshots.
- Rate-limit login and sensitive mutations; lock or throttle repeated authentication failures.
- The implemented login limit is per network source and aggregate per process. Before using a shared ingress, configure separate edge abuse controls.
- Sanitize user content for UI rendering; restrict CORS to known origins.
- Redact secrets and personal/request data from logs. Use correlation IDs and safe error messages.

## Audit and threat scenarios

Audit config publication, request submission, assignment, decisions, corrections, escalation, access-sensitive admin changes, and failed authorization where useful. Audit records are append-only at the DB privilege level. Threat model includes forged decisions, privilege escalation, workflow tampering, duplicate retries, concurrent decisions, notification spoofing, data leakage, and malicious rule payloads.

Workflow and purchase events are persisted in the domain transaction. Notification-oriented outbox messages contain record identifiers and revision numbers. Historical payloads and decision comments are available only through authorized reads.

Inbox queries constrain every read and write to the JWT subject. Notification text uses generic operational descriptions, and record links require the existing visibility predicate. Outbox retry is restricted to identity operators and audited. An escalation recipient must be configured explicitly, enabled, and hold both the approver and senior management roles. Escalation has no permission or state-transition side effects.

Reporting applies role and record filters before aggregate calculation. Requesters receive their own request data, while approver task statistics require assignment and the matching stage role. Workflow admins and auditors can review tenant-level operational and evaluation data. The measurement append endpoint requires a workflow administrator. Report access grants no approval authority. Internal Micrometer instruments use bounded labels, and public actuator routes remain limited to health endpoints.

## Operational controls

Separate migration credentials from runtime credentials; rotate secrets; patch dependencies; back up and test restore; review access; monitor authentication and authorization failures. Security review and data-retention approval are pilot release gates.

## Organizational authorization

Only IDENTITY_ADMIN manages departments and approves signups. Membership grants no role. The public directory is opt-in and rate limited. Submission, task reads and decisions constrain scoped assignments to current eligible users. Transfers revoke sessions and leave history pinned. [Recovery rules](departments.md#route-and-recover) keep blocked decisions explicit.

## Preview and readiness boundaries

Selection and previews require REQUESTER. The server derives membership from the active account and checks the workflow again during submission under the existing locks. Preview is advisory. It reserves no assignee, returns no candidate identity and makes no decision. Amount rules and assignment eligibility are evaluated again on submit. The preview version participates in the idempotency hash when supplied. Corrections use the owned returned request. Readiness and directory filters require IDENTITY_ADMIN. Readiness never changes roles or membership. Protected identity operators cannot be disabled or stripped of their role through the business role editor.

## RC1 review limits

[Automated checks and dependency review](suggested_release_notes.md#verification) cover scoped assignment, role and membership changes, replay, concurrent decisions and revoked sessions. Synthetic provisioning is explicit and local. It grants roles only after assigning membership to newly created fixtures. See [image findings](container_scan.md). Production delivery, independent review and operational acceptance remain pending.
