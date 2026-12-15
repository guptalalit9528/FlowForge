# FlowForge role permission matrix

| Role | Identity administration | Purchase access policy | Workflow administration policy | Audit policy |
| --- | --- | --- | --- | --- |
| `IDENTITY_ADMIN` | Create/list/read local users, replace business roles, activate or deactivate business users | Needs separate business roles | Needs `WORKFLOW_ADMIN` | Needs `AUDITOR` |
| `REQUESTER` | Own profile and password | Read own request | — | — |
| `APPROVER` plus `MANAGER` | Own profile and password | View an assigned request and decide a matching open manager task, except self-approval | — | — |
| `APPROVER` plus `FINANCE` | Own profile and password | Same policy for finance tasks | — | — |
| `APPROVER` plus `SENIOR_MANAGEMENT` | Own profile and password | Same policy for senior management tasks | — | — |
| `WORKFLOW_ADMIN` | Own profile and password | Business roles required separately | Manage workflow definitions, drafts and publication | — |
| `AUDITOR` | Own profile and password | Read authorized request information in this single tenant | — | Read-only audit policy |
| Disabled or revoked session | — | — | — | — |

Every enabled user with an active session can view their own identity, change their password, and log out. The assignee, matching stage role, current revision and open task state govern approval authority. Users may have multiple business roles. The account API protects operator accounts and limits role assignment to business roles. The database remains the single-tenant boundary. Auditors can read published workflow versions and request timelines.

## Department permissions

| Actor | Allowed scope |
| --- | --- |
| Public | Listed choices under enabled policy and signup as REQUESTER |
| Account holder | Own membership and authorized request history |
| IDENTITY_ADMIN | Directory, members, approval, transfer and blocked assignment recovery |
| WORKFLOW_ADMIN | Department choices and scope configuration |
| AUDITOR | Department choices for authorized reporting |
| Assigned approver | Decisions subject to current role, eligibility, scope and separation of duties |

A department name never grants a role. See [membership rules](departments.md).
