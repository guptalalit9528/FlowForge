# FlowForge quick guide

## Set up your account

Open [Register](http://127.0.0.1:8080/register). Choose your department from the Department ID list and provide a unique email and passphrase. In the demo use an example.invalid address and open [Mailpit](http://127.0.0.1:8025). Verify the link. If review is enabled, wait for an identity administrator before signing in. My profile shows the approved department.

## Prepare the organization

1. Identity administrators open [Departments](http://127.0.0.1:8080/admin/departments). Create or activate a department and explicitly choose whether to list it for registration. Open Users from a department row to search members by name or email.
2. From Membership approvals, confirm the applicant's membership independently. Approve or reject the request. For existing accounts open User administration and use the membership, department, role, verification and account filters. Open the account to assign or change its department. The affected user will need to sign in again.
3. To authorize a manager, verify the department and enabled status, then select **Approver** and **Manager** together. Preserve other authorized roles and confirm Save roles. Provide another eligible manager if the manager also submits purchases. Review other stage roles separately.
4. Open [Organization readiness](http://127.0.0.1:8080/admin/readiness). Check accounts without membership, missing managers, registration visibility, workflow gaps and blocked assignments. Use Departments to recover a blocked step after restoring eligibility or providing another authorized approver.

| Department indicator | Meaning |
| --- | --- |
| Ready | All current routes have potential coverage and registration is open |
| Configuration required | At least one route has coverage, but the department lacks a manager or some stage coverage |
| Warning | Coverage is present but public intake is closed |
| Blocked | No fully covered active workflow |
| Inactive | Department is retired from use |

This is a configuration check. It includes all conditional stages and cannot predict the requester. A specific purchase may need fewer stages or exclude the only available candidate. Unassigned service and operator accounts may be intentional. Missing Finance or Senior Management stages are advisory. Check whether the policy requires them.

## Configure a request type

Workflow administrators open Workflows, create a definition with a distinctive employee-facing name, configure stage roles, scopes, conditions and deadlines, then save and validate the draft. Publish the saved version. Check Published version history and run a preview. Retiring a workflow closes it to new purchases. A new publication changes future submissions while previous requests keep their versions.

## Submit and track

1. Choose [New request](http://127.0.0.1:8080/requests/new). Check the read-only department. If it is incorrect, contact an identity administrator.
2. Choose the request type by name. In the demo choose **Department purchase (department approval)** for IT or HR. Enter the total in INR and describe what is needed and why. The existing purchase model uses one total and one purpose.
3. Review the expected roles, scope and SLA. Missing approvers block submission. Save a draft while the administrator resolves coverage. Open it from Purchase requests to edit or submit.
4. Confirm the amount and approval path. If publication changed, review the refreshed route before confirming again. For corrections, follow the recorded instructions and resubmit against the original department and policy.
5. Open Purchase requests and select the reference. Follow the highlighted open stage, waiting stages, deadlines, decisions, revisions and audit events. Notifications show assignments and outcomes.

## Review and report

Approvers open Approval inbox and inspect amount, age, department and due date. Open a task and review the purchase and previous decisions. Approve, reject or return for correction. Supply a reason for rejection or correction and confirm. If the assignment changed, return to the inbox. Decision history lists earlier decisions.

Open Operational reports. Apply a UTC date range first, then select a workflow observed in that period and a request status. The default range covers 30 days. The end date is exclusive. Auditors and workflow administrators can also filter by department at submission. Compare completed lead times, overdue counts, SLA compliance and potential bottlenecks. Bars use the largest displayed observation as their scale. Missing observations do not imply zero duration. Research evidence and cost assumptions stay separate.

[See verified examples and screenshots](../README.md#screenshots).

## Frozen local demonstration

The [local roster and walkthrough](local_release_demo.md) covers ten departments. The original seven shared and baseline identities remain unassigned by design. Use a dedicated department employee to demonstrate local manager routing. Keep automated demonstration cases separate from participant observations.
