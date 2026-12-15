# FlowForge

FlowForge routes purchase requests through department managers, Finance and Senior Management. A requester can preview the route before submitting. Approvers see their assigned work, and auditors can follow the recorded decisions.

**v0.1.0-rc.2 · local security candidate.** Review [scan scope and rollback](docs/container_scan.md). Human evaluation, financial approval and operational acceptance are pending.

![A synthetic purchase request and its approval preview](reports/verification/release-candidate/preview.png)

## Architecture

React and TypeScript run in the browser. Nginx serves the client and proxies API calls to a Java 21 Spring Boot service. PostgreSQL 17 stores identities, versioned workflows, tasks and audit records. Flyway manages the schema. Mailpit captures verification mail in the local demo.

Start with the [architecture diagram](docs/system_architecture.md), [data model](docs/database_design.md), [submission sequence](docs/diagrams/request_submission_sequence.mmd) and [approval sequence](docs/diagrams/approval_decision_sequence.mmd). The [permissions matrix](docs/role_permission_matrix.md) and [authentication design](docs/authentication_design.md) describe access boundaries.

## Local setup

Use PowerShell, Docker Desktop with Linux containers and Compose v2, and Python 3. Run from the checkout root on an isolated machine. Reserve loopback ports 18082 and 18025. Before building, supply the authorized private aggregate file at `reports/baseline_metrics.csv`. Its redistribution is outside the release. Never substitute raw event logs. Use synthetic data only. Read the [scan report](docs/container_scan.md) first.

```powershell
python -B backend/scripts/release-fingerprint.py
$envFile = "$env:LOCALAPPDATA\FlowForge\rc2\demo.env"
New-Item -ItemType Directory -Force (Split-Path $envFile) | Out-Null
if (!(Test-Path $envFile)) { Copy-Item backend/.env.example $envFile }
```

On first setup edit the private file outside Git. Use a password manager to fill the three database password fields, FLOWFORGE_DEMO_PASSWORD and FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD with five distinct random passphrases (e.g. 32 alphanumeric characters each). Set FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL to `identity-admin@example.invalid` and FLOWFORGE_JWT_SIGNING_KEY to standard Base64 of 32 cryptographically random bytes. Set FLOWFORGE_WEB_PORT to 18082 and FLOWFORGE_MAIL_PORT to 18025. Keep other defaults. Existing volumes require their original credentials.

```powershell
$demo = @('--env-file', $envFile, '-p', 'flowforge-rc2demo', '-f', 'compose.production.yaml', '-f', 'compose.demo.yaml')
docker compose @demo config --quiet
docker compose @demo up -d --build --wait
docker compose @demo ps
.\backend\scripts\setup-demo-organization.ps1 -EnableDemo -Port 18082 -EnvFile $envFile
```

Open [FlowForge](http://127.0.0.1:18082) and use `zz-requester-001@example.invalid` with the private demo passphrase. Use [Mailpit](http://127.0.0.1:18025) only for local verification mail. Follow the [five-minute walkthrough](docs/local_release_demo.md) or [user guide](docs/enterprise_user_guide.md). Stop with `docker compose @demo stop` in the same shell to preserve the database. Keep the demo override and shared fixture credentials isolated from real users.

## Screenshots

These synthetic examples illustrate the UI. Counts and dates vary across runs.

| Requester | Approver | Administrator and auditor |
| --- | --- | --- |
| [Mobile preview](reports/verification/release-candidate/mobile-preview.png) | [Inbox](reports/verification/release-candidate/inbox.png) | [Organization readiness](reports/verification/release-candidate/readiness.png) |
| [Desktop preview](reports/verification/release-candidate/preview.png) | [Decision history](reports/verification/release-candidate/approval.png) | [Operational reports](reports/verification/release-candidate/reports.png) |

## Verification and limitations

See the [recorded test results](docs/suggested_release_notes.md#verification), [security review checklist](docs/independent_security_review.md) and [owner actions](docs/release_owner_checklist.md). To repeat the automated checks with Java 21, Docker and Node installed, see the [backend](.github/workflows/backend.yml) and [frontend](.github/workflows/frontend.yml) workflows.

The locally supplied aggregate baseline CSV supports the build and reporting. Historical event logs describe different processes. They cannot establish a causal improvement, time savings or ROI. No participant outcomes are claimed. Study materials, raw data, licensed papers, credentials and private evidence stay outside the publication set.
