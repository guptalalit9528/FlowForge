# FlowForge v0.1.0-rc.2 · proposed local candidate

Proposed commit `Harden FlowForge container images and remediate security findings`. The annotated tag requires separate owner approval.

## Security changelog

- Digest-pinned multi-stage builds, patched nginx and Temurin Java 21 runtimes, PostgreSQL 17.12 with non-root startup and a separately named volume.
- Dropped Linux capabilities, read-only web and application roots, restricted temporary storage, resource limits and explicit demo isolation.
- [Container findings, review limits and rollback](container_scan.md). No production or independent security approval.

## Verification

Run `python -B backend/scripts/release-fingerprint.py`. The [152-file manifest](../reports/verification/release-candidate/rc2.sha256) has SHA-256 `e576c8beb125f3d630fe767a7d0575205bcb361ea79ccd48883e80735168f022`. The RC1 source manifest remains separate.

Fresh local verification used the existing authorized aggregate CSV. The repository excludes that data. Supply it privately before Maven verification or startup.

| Area | Result |
| --- | --- |
| Java | 32 unit tests with zero failures and one integration suite passed in each of two runs. Native PostgreSQL 17.12 and Testcontainers Bookworm were used. The host compiled for Java 21 using JDK 25. Container builds and runtime used Java 21. |
| Web | Clean npm install, typecheck, ESLint, 14 unit tests and production build passed. |
| Browser and API | All six specs passed separately against isolated fixtures. These cover accounts, policy, departments, department rules, organization routing and the workspace. |
| Routing | Seven purchase scenarios, 30 department routes and 30 rejected cross-department decision attempts passed. |
| Operations | Notification ownership, reminders, synthetic SLA breach and escalation, reporting, hypothetical cost calculation and missing-input handling passed. |
| Restore | Content, constraints and grants matched before and after restored startup. |

Initial runs exposed an obsolete JAVA_HOME, stale connections after replacing a test database, login rate limiting, shared fixture history and missing SLA test configuration. Reruns selected a current JDK, restarted isolated services, separated fixtures and respected login cooldowns. The purchase script used a temporary loopback backend port for readiness. The SLA drill used a 1-second polling interval and senior@example.invalid in a disposable stack. Production policies were unchanged.

No actual human observations or financial savings are claimed. Follow the [owner checklist](release_owner_checklist.md) before moving beyond local review.
