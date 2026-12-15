# FlowForge RC2 system architecture

## Architectural style

FlowForge uses a single deployable Spring Boot modular monolith backed by PostgreSQL. Package boundaries enforce domain ownership while avoiding distributed transactions and message-broker operations in the first pilot. All human approval decisions remain explicit user actions. Routing, notifications, SLA checks, history, and analytics are automated.

## Context and components

```mermaid
flowchart LR
  U[Employee, approver, admin or auditor] --> WEB[React and Nginx]
  WEB --> API[Spring Boot REST API]
  API --> SEC[Authentication and authorization]
  API --> WF[Workflow configuration and versioning]
  API --> REQ[Request lifecycle]
  REQ --> RULE[Deterministic rule evaluator]
  REQ --> TASK[Approval task engine]
  REQ --> AUD[Audit service]
  REQ --> OUTBOX[Notification outbox]
  SLA[SLA scheduler] --> TASK
  SLA --> OUTBOX
  WF --> DB[(PostgreSQL)]
  SEC --> ORG[Department directory and membership review]
  ORG --> DB
  REQ --> SNAP[Submission department snapshot]
  SNAP --> DB
  SNAP --> REPORT[Authorized analytics]
  TASK --> ELIG[Role and current department eligibility]
  ELIG --> ORG
  SEC --> DB
  REQ --> DB
  TASK --> DB
  AUD --> DB
  OUTBOX --> DB
  OUTBOX --> INBOX[In-app notifications]
  SEC --> MAIL[Account email via SMTP]
  API --> REPORT
  REPORT --> DB
```

## Data flow

The React application uses the same-origin gateway for the Spring Boot API. Department membership and authorization roles are separate. A route preview evaluates published rules and current eligibility. On submission, the service validates the preview version, pins the workflow and department, and creates tasks, audit events and outbox records in a transaction. Corrections keep the original version and department.

The active assignee makes the decision. The next task opens only after the previous decision allows it. SLA processing can send reminders and escalate overdue work. It cannot grant approval. Reports use the submission snapshot and the viewer's record scope.

## Deployment

The local demo uses four containers. Nginx serves the React bundle and proxies API calls. Spring Boot and PostgreSQL run on private networks. Mailpit captures account emails only for the local demonstration. See [the security design](security_design.md) and [container findings](container_scan.md).

## Diagram sources

- [Entity relationships](diagrams/entity_relationship.mmd)
- [Request submission](diagrams/request_submission_sequence.mmd)
- [Decision transaction](diagrams/approval_decision_sequence.mmd)
- [Request state machine](diagrams/approval_state_machine.mmd)
- [Purchase flow](diagrams/to_be_flowforge.mmd)
