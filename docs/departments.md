# Departments in FlowForge

## Register and review

1. Sign in as an identity administrator. Open Departments → Create department. Enter a permanent code such as DEPT-011 and a unique name. Enable registration for the department if its name and code may be public. Save and check the member list.
2. In another browser session open /register. Choose the Department ID by code and name. The required select sends the UUID. For the demo use a unique example.invalid address. Open Mailpit and confirm the link.
3. If approval is required, open Users, filter PENDING and search by email. Review the requested department against an independent organizational record before approving. Rejection declines the registration. The approved membership belongs to the account. Public signup grants REQUESTER only.
4. Sign in and open My profile. Use the Users page to search by code or filter by department. A member cannot use profile edits to transfer.

In production registration and public department discovery are closed by default. For approved public intake configure FLOWFORGE_REGISTRATION_ENABLED=true and FLOWFORGE_PUBLIC_DEPARTMENTS=true, configure [SMTP and the trusted origin](authentication_design.md), and explicitly allow individual departments. New registrations outside the local demo require administrator review even if the general approval flag is disabled. Without public discovery, use operator-managed accounts and assign membership in Users. There is no invitation portal. Keep existing email and domain safeguards enabled.

The local Compose demo explicitly enables discovery and allows automatic membership after verification. Set DEMO_APPROVAL_REQUIRED=true or DEMO_AUTO_MEMBERSHIP=false before starting it to exercise review. Policy is recorded at registration. Mailpit is private test infrastructure.

## Data and upgrade

V10 adds department, UUID memberships on app_user, purchase_department and scope fields on approval_task. Codes use 2–32 uppercase letters, digits, underscores or hyphens starting with a letter. Names are trimmed and unique ignoring case. Activation and registration eligibility are separate. Deactivate to retire a code. No department delete operation exists.

Leave the original PostgreSQL volume attached and retain the Compose project name. V1–V9, previous decisions, revisions and published policies stay in place. Existing accounts remain unassigned. Review each account against the organization roster, assign active departments in Users and verify the members under Departments. Include eligible managers before enabling scoped workflows. Do not infer membership from a role, an email suffix or the most recent request. The administrator can continue working without membership.

Assignments, transfers and status changes revoke affected sessions. Ask affected users to sign in again. Role grants remain independent. Operators manage transfers directly after approval outside the system. Department changes are audited.

## Route and recover

Workflow administrators publish a new version with the required role, condition, scope and SLA per stage. SAME_DEPARTMENT uses the requester's approved membership at first submission. SPECIFIC_DEPARTMENT requires a configured department UUID. ORGANIZATION_WIDE allows eligible role holders without a department restriction and is the compatibility default for older policies. Existing fixed assignees must still satisfy eligibility. An inactive department cannot supply approvers.

The demo creates ten synthetic departments and dedicated IT and HR managers only in the demo database. Open New request and select Department purchase (department approval). For INR 80,000 the route is department manager → Finance → Senior Management. Finance starts at INR 10,000 and senior review applies above INR 50,000. Both use organization scope in this example. The original Demo purchase approvals remains available for organization-wide purchases. For complete coverage across the ten original departments use the [opt-in local setup](local_release_demo.md). An operator must authorize any additional department managers.

First submission records an immutable UUID, code and name snapshot when membership exists. Transfers and renames do not move old requests. A correction keeps the pinned version and the original department context. New submissions use current membership. No manager from another department can substitute for a missing scoped manager. A missing eligible assignee fails the operation without advancing it.

If an assignee loses eligibility, inspect blocked tasks under Departments. Restore the appropriate eligibility or provision another eligible approver, then use recovery. The server checks the assignment again, preserves the original scope and excludes the requester. Recovery is audited and does not approve the task. Restore the original eligibility where a fixed target prevents substitution.

## Reports

Use the department filter on Reports to compare submitted, pending, approved and rejected counts, duration, overdue work, SLA results and bottlenecks over the same date range. The filter uses submission membership, including historical IDs for retired departments. Unassigned historical records remain in unfiltered results. Existing authorization and record visibility still apply. Joining Finance grants no financial reporting rights.

See the [API](api_design.md#department-api) and [verification report](suggested_release_notes.md#verification).

## Operational checks

[Organization readiness](enterprise_user_guide.md#prepare-the-organization) checks coverage per active department and shows missing managers and unavailable stages. From Departments, follow Users to search members, review their active status and assign authorized roles. Counts distinguish active members from pending requests. The generic configuration check includes conditional stages. The employee preview excludes the actual requester and uses the amount to decide which stages apply.
