# Independent security review · RC2

**Pending.** Obtain written authorization defining the exact revision, isolated target, test accounts, allowed actions, time window, stop conditions and private reporting contact. Use synthetic records only. Stop on unexpected real data or service disruption.

- [ ] Record the commit, source fingerprint, image identities and environment. Review the [scan findings](container_scan.md) and document disposition, owner and retest date.
- [ ] Check registration, email verification, password recovery, session expiry, logout and revocation against the [identity design](authentication_design.md). Review key storage and rotation.
- [ ] Use the [permissions matrix](role_permission_matrix.md) to confirm department isolation, role changes, separation of duties, self-approval prevention and report visibility.
- [ ] Review validation, transaction boundaries, duplicate submission handling, concurrent decisions, policy versioning and audit completeness.
- [ ] Check browser and API transport controls, cookie settings, origin restrictions, secret redaction, least-privilege database access and backup handling. Confirm demo settings stay isolated.
- [ ] Review repository contents and history, CI permissions, dependency provenance, image findings, data minimization and retention with the owner.
- [ ] Deliver sanitized evidence privately with scope, exclusions, severity, impact, remediation owner and retest status. Record reviewer identity, date and residual risks. Obtain separate owner and operations decisions.

## Acceptance record for a separate reviewer

Use one row per control. Record case ID, expected and observed behavior, evidence reference, pass/fail/untested, residual risk and dated retest. Missing evidence stays open.

|ID|Check on a disposable fixture|Expected evidence|
|---|---|---|
|A1|Register, verify, recover, compare unknown account responses|Uniform public response where intended, expiring single-use links, no tokens in logs|
|A2|Review BCrypt parameters, login and resend throttles across window boundaries|Salted hashes, enforced limits, documented process restart and replica behavior|
|A3|Refresh, reuse old session, sign out everywhere and deactivate|Rotation and revocation enforced, access-token lifetime documented|
|A4|Inspect browser cookies, origin, CORS and CSRF handling for all writes|Secure production cookies with appropriate scope and SameSite, HttpOnly for credentials, cross-site writes denied|
|B1|Compare two departments, two owners and an auditor on lists, direct record references and history|Server enforces role, department and record ownership including IDOR protection|
|B2|Review role assignment, transfer, membership approval, route selection and inbox decisions|No self-grant, self-approval or unauthorized cross-department action|
|C1|Publish a new version during a pending request, return and resubmit|Old policy and revisions preserved, restart correct|
|C2|Repeat submission and coordinate two approvers on a test item|One legal transition, atomic audit, state and outbox, rollback on error|
|C3|Review retry deduplication, reminder and escalation deadlines|No lost committed event, duplicates handled or documented|
|C4|Compare financial calculations with zero costs, negative benefit and missing inputs|Undefined ROI and payback distinguished, no implicit savings|
|D1|Match built images to trusted digests and scan reports, inspect effective users, mounts and privileges|Justified exceptions, minimal capabilities and filesystem writes|
|D2|Review private networking, TLS, secrets, role grants and encrypted restore|Only authorized edge accessible, DB and management isolated, recovery demonstrated|
|D3|Review alert delivery and signup defaults with operators|No demo or open enrollment by accident, accountable responders|

Independent disposition, reviewer, authorization reference, scope exceptions and sign-off date remain open.
