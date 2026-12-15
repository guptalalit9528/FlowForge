# FlowForge RC2 · local demonstration only

Use an isolated machine and synthetic data. The following commands reuse the configured local demo project and its existing volume. Start Docker Desktop first. For a fresh checkout follow the [private setup instructions](../README.md#local-setup) first. See the [container review](container_scan.md) before starting. Never reuse its secrets or demo override in production.

```powershell
# Run from the repository root.
$envFile = "$env:LOCALAPPDATA\FlowForge\rc2\demo.env"
docker compose --env-file $envFile -p flowforge-rc2demo -f compose.production.yaml -f compose.demo.yaml up -d --build --wait
docker compose --env-file $envFile -p flowforge-rc2demo -f compose.production.yaml -f compose.demo.yaml ps
```

The original RC2 environment was provisioned. Fresh environments require the opt-in script below for all ten departments. To verify or provision these fixtures explicitly, run this from the project root.

```powershell
.\backend\scripts\setup-demo-organization.ps1 -EnableDemo -Port 18082 -EnvFile $envFile
```

The script accepts a numeric loopback port and a local EnvFile path. It requires the demo profile's Mailpit capture flag, an example.invalid operator and existing active departments. It checks the roster before creating missing identities. For new users only, it creates a role-free account, assigns membership and then assigns the two manager roles or the single requester role. It signs the operator out. A repeated run creates no duplicates. Login and logout still create normal session and audit records. On a collision, partial setup or unexpected roles, review that exact fixture in User administration. The script refuses to change existing identities. No startup job invokes it.

## Private credential retrieval

The owner can open %LOCALAPPDATA%\FlowForge\rc2\demo.env privately on the configured Windows machine. FLOWFORGE_DEMO_PASSWORD is for synthetic business accounts. FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL and FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD are separate operator settings. Use the current private credential if the operator has since changed it. Never paste this file, a password, a verification link or a session token into slides, source control or logs. Use a new unique passphrase for registration.

All local names in the following tables end in **@example.invalid**. Type the full address in the login email field if the picker omits a fixture.

| Department | Requester | Manager |
| --- | --- | --- |
| 001 Information Technology | zz-requester-001 | z-it-manager |
| 002 Human Resources | zz-requester-002 | z-hr-manager |
| 003 Finance | zz-requester-003 | zz-manager-003 |
| 004 Operations | zz-requester-004 | zz-manager-004 |
| 005 Procurement | zz-requester-005 | zz-manager-005 |
| 006 Administration | zz-requester-006 | zz-manager-006 |
| 007 Research and Development | zz-requester-007 | zz-manager-007 |
| 008 Marketing | zz-requester-008 | zz-manager-008 |
| 009 Sales | zz-requester-009 | zz-manager-009 |
| 010 Customer Support | zz-requester-010 | zz-manager-010 |

| Existing unassigned local name | Use and owner action |
| --- | --- |
| requester | Legacy organization-wide submissions. Use a department requester above for local approvals. |
| manager | Legacy organization-wide manager. Assign a department only if deliberately changing the baseline. |
| finance | Shared Finance stage across departments. Keep organization-wide. |
| senior | Shared Senior Management stage. Keep organization-wide. |
| workflow-admin | Draft, validate and publish policies. No department required. |
| identity-admin | Protected identity operator. Use the separate operator credential. |
| auditor | Read-only histories and operational reports. No department required. |

These seven existing synthetic accounts are expected to appear in the readiness count. No personal accounts requiring transfer were identified. For any verified human account added later, review the roster independently, then use User administration → account → Assign department. Review affected assignments after the change and require a fresh login.

## Five-minute walkthrough

Prepare separate browser profiles for the requester, IT manager, Finance, Senior Management and auditor, or sign out completely between roles. Separate tabs can share a session. Pre-open the approver inboxes. Use [Login](http://127.0.0.1:18082/login) and keep the local mailbox private.

1. **0–1 minute** — [Register](http://127.0.0.1:18082/register) with a unique example.invalid address. Select DEPT-001. Confirm the email in [Mailpit](http://127.0.0.1:18025). If approval is enabled, use Membership approvals as the operator to confirm the requested IT membership. Sign in as the new requester.
2. **1–2 minutes** — Open [New request](http://127.0.0.1:18082/requests/new). Check Information Technology, select **Department purchase (department approval)**, and enter a synthetic purpose. Try 8000, 25000 and 80000. Wait for each preview. Confirm 80000 and note the reference.
3. **2–4 minutes** — Open [Approval inbox](http://127.0.0.1:18082/tasks) as z-it-manager, then finance, then senior. Match the reference and purpose, review details and confirm Approve at each step. Refresh the inbox if necessary. Decisions are explicit human actions.
4. **4–5 minutes** — Return to [Notifications](http://127.0.0.1:18082/notifications) as the requester. Open the approved purchase and show the three decisions and audit history. As auditor open [Reports](http://127.0.0.1:18082/reports), select IT for the relevant UTC dates and apply filters. Describe the records as synthetic. End with [Readiness](http://127.0.0.1:18082/admin/readiness) as identity administrator.

The schedule is a presentation plan. No participant timings or financial effects were measured. For a controlled study use a separate approved environment and [the owner checklist](release_owner_checklist.md).
