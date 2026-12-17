# FlowForge

[![Backend](https://github.com/guptalalit9528/FlowForge/actions/workflows/backend.yml/badge.svg?branch=main)](https://github.com/guptalalit9528/FlowForge/actions/workflows/backend.yml)
[![Frontend and full-stack smoke](https://github.com/guptalalit9528/FlowForge/actions/workflows/frontend.yml/badge.svg?branch=main)](https://github.com/guptalalit9528/FlowForge/actions/workflows/frontend.yml)

FlowForge routes purchase requests through department managers, Finance and Senior Management. A requester can preview the route before submitting. Approvers see their assigned work, and auditors can follow the recorded decisions.

**v0.1.0-rc.2 · local security candidate.** Review [scan scope and rollback](docs/container_scan.md). Human evaluation, financial approval and operational acceptance are pending.

![A synthetic purchase request and its approval preview](reports/verification/release-candidate/preview.png)

## Architecture

React and TypeScript run in the browser. Nginx serves the client and proxies API calls to a Java 21 Spring Boot service. PostgreSQL 17 stores identities, versioned workflows, tasks and audit records. Flyway manages the schema. Mailpit captures verification mail in the local demo.

Start with the [architecture diagram](docs/system_architecture.md), [data model](docs/database_design.md), [submission sequence](docs/diagrams/request_submission_sequence.mmd) and [approval sequence](docs/diagrams/approval_decision_sequence.mmd). The [permissions matrix](docs/role_permission_matrix.md) and [authentication design](docs/authentication_design.md) describe access boundaries.

## Local setup

Use PowerShell, Docker Desktop with Linux containers and Compose v2, and Python 3. Run from the checkout root on an isolated machine. Reserve loopback ports 18082 and 18025. If the original local release already uses those ports, stop it first or choose unused ports for the new demo. The public setup below mounts two invented rows from the test resources. It does not require private research data. For an authorized historical run only, supply `reports/baseline_metrics.csv` locally and omit `-f compose.synthetic.yaml`. Never commit that file. Use synthetic data only. Read the [scan report](docs/container_scan.md) first.

```powershell
python -B backend/scripts/release-fingerprint.py
$envFile = "$env:LOCALAPPDATA\FlowForge\public-demo\demo.env"
New-Item -ItemType Directory -Force (Split-Path $envFile) | Out-Null
if (!(Test-Path $envFile)) { Copy-Item backend/.env.example $envFile }
```

On first setup edit the private file outside Git. Use a password manager to fill the three database password fields, FLOWFORGE_DEMO_PASSWORD and FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD with five distinct random passphrases (e.g. 32 alphanumeric characters each). Set FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL to `identity-admin@example.invalid` and FLOWFORGE_JWT_SIGNING_KEY to standard Base64 of 32 cryptographically random bytes. Set FLOWFORGE_WEB_PORT to 18082 and FLOWFORGE_MAIL_PORT to 18025. Keep other defaults. Existing volumes require their original credentials.

```powershell
$demo = @('--env-file', $envFile, '-p', 'flowforge-public-demo', '-f', 'compose.production.yaml', '-f', 'compose.demo.yaml', '-f', 'compose.synthetic.yaml')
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

## Test a clean checkout

The original RC2 [backend run](https://github.com/guptalalit9528/FlowForge/actions/runs/49621978643) copied zero research resources and returned HTTP 500 for the baseline API. The [browser run](https://github.com/guptalalit9528/FlowForge/actions/runs/49621978538) timed out waiting for a historical row. Both checks now use [the same synthetic fixture](backend/src/test/resources/fixtures/synthetic-baseline.csv) through the Maven test classpath and a read-only [Compose override](compose.synthetic.yaml). Its `synthetic_dataset` header identifies the data to the API. Keep that header intact.

Use Java 21, unzip, Docker with Compose v2, Node 22.12+ and npm. Run in a Linux shell from the repository root. Testcontainers starts a disposable PostgreSQL instance. No private CSV or demo credentials are needed for these commands.

```bash
(cd backend && bash ./mvnw -B -ntp -Ppostgres-it verify)
(cd frontend && npm ci && npm run lint && npm run typecheck && npm test && npm run build)
```

For the browser smoke test, use a fresh public demo database with the synthetic override above. In the same PowerShell session run the following before entering other purchases.

```powershell
$env:FLOWFORGE_E2E_URL = 'http://127.0.0.1:18082'
$env:FLOWFORGE_TEST_SYNTHETIC_BASELINE = 'true'
$env:FLOWFORGE_DEMO_PASSWORD = (Get-Content $envFile | Where-Object { $_ -match '^FLOWFORGE_DEMO_PASSWORD=' }) -replace '^FLOWFORGE_DEMO_PASSWORD=', ''
Push-Location frontend
try {
    npx playwright install chromium
    npm run test:e2e
} finally {
    Pop-Location
    Remove-Item Env:FLOWFORGE_DEMO_PASSWORD
    Remove-Item Env:FLOWFORGE_TEST_SYNTHETIC_BASELINE
    Remove-Item Env:FLOWFORGE_E2E_URL
}
```

The workspace smoke test exercises the public baseline. Additional suites require their own disposable mail, department or organization fixtures. For local verification of the original historical total, authorized users can run `bash ./mvnw -B -ntp -Ppostgres-it -Dflowforge.test.historical=true clean verify` from backend with the private file in place. Maven copies the local aggregate into that build. Keep its outputs private.

## Verification and limitations

See the [recorded test results](docs/suggested_release_notes.md#verification), [security review checklist](docs/independent_security_review.md) and [owner actions](docs/release_owner_checklist.md). To repeat the automated checks with Java 21, Docker and Node installed, see the [backend](.github/workflows/backend.yml) and [frontend](.github/workflows/frontend.yml) workflows.

The public fixture is labeled synthetic in the API and UI. It provides no research evidence. Historical event logs describe different processes. They cannot establish a causal improvement, time savings or ROI. No participant outcomes are claimed. Study materials, raw data, licensed papers, credentials and private evidence stay outside the publication set.

## From a spreadsheet to a decision

Email handoffs can separate a decision from the version that was reviewed. FlowForge keeps a purchase, its corrections and its decision trail together. The research question is whether that changes active human effort under equivalent workload and policy.

```mermaid
flowchart LR
  Register --> Verify --> Membership[Account and membership checks]
  Membership --> Login --> Preview[Department and amount preview]
  Preview --> Submit[Submit and pin version]
  Submit --> Manager
  Manager -->|when required| Finance
  Finance -->|when required| Senior
  Manager -->|last stage| Approved
  Finance -->|last stage| Approved
  Senior --> Approved
  Manager -->|return| Correction
  Correction -->|new revision| Manager
  Finance -->|reject| Rejected
```

This diagram illustrates selected paths. See the [ER diagram](docs/diagrams/entity_relationship.mmd), [state machine](docs/diagrams/approval_state_machine.mmd) and [API design](docs/api_design.md). The React client uses Vite, TanStack Query and CSS. Spring Security combines short-lived access tokens, rotated refresh sessions and server-side record authorization. The outbox separates committed decisions from notification delivery.

|API under /api/v1|Purpose|
|---|---|
|GET /auth/policy|Discover registration policy|
|POST /requests/preview|Inspect route before submission|
|POST /requests|Submit an authorized purchase|
|POST /tasks/{id}/decisions|Act on an assigned task|

For a [five-minute demo](docs/project_demo_script.md) use only the local synthetic setup. The two SYNTHETIC_BENCHMARK aggregates represent ten invented cases. Operational analytics instead summarize activity in the current database. Historical BPI event logs provide elapsed-time context. A future counterbalanced human comparison must measure active work separately.

## Evidence by revision

At 0941fed, [backend](https://github.com/guptalalit9528/FlowForge/actions/runs/49825906209) and [frontend](https://github.com/guptalalit9528/FlowForge/actions/runs/49825906250) passed. Hosted checks passed 32 unit, one PostgreSQL integration, 14 frontend and one browser smoke test. Five additional browser cases required isolated fixtures. All five passed separately, one after a minute-boundary failure and unchanged retry. The proposed [manual browser workflow](.github/workflows/isolated-browser.yml) isolates those cases per runner and requires a pass in each job. Hosted execution of that workflow remains unverified.

The hardened containers restrict privileges and network exposure. Scan findings depend on image, database and package coverage. See the [independent review checklist](docs/independent_security_review.md). No production deployment, external audit or measured labor savings are claimed.
