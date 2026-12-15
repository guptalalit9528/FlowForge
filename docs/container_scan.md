# FlowForge RC2 security remediation and deployment

15 December 2026 · local evaluation only. No release tag or production sign-off is implied.

## Container changes

| Service | Original running ID | Candidate running ID | RC1 critical / high / medium / low / unknown | RC2 in the same order |
| --- | --- | --- | --- | --- |
| Web | f296cb2a6e2d | 165a2a12345d | 5 / 28 / 30 / 57 / 0 | 0 / 0 / 0 / 0 / 0 |
| Java | a525b988209a | c34231076264 | 0 / 3 / 165 / 29 / 0 | 0 / 0 / 0 / 0 / 0 |
| PostgreSQL | 1eff563f6c86 | aa4064eeca0e | 4 / 126 / 280 / 215 / 79 | 0 / 0 / 0 / 0 / 0 |
| Mailpit | 1f1a10999bb1 | 1f1a10999bb1 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 |

Trivy 0.77.0 reported 166 critical/high package matches in RC1. None remained detectable in the final runtime filesystems. All severities were included, with no ignores, exceptions or unfixed filter. The database update check retained schema 2, updated 2026-12-15 13:08:55 UTC. Java DB schema 1 was updated at 01:02:55 UTC. Both comparisons use the same snapshot. The original app and web layer archives were unavailable. The reference tags were 21082b46d8b3 and ca39f2eead15. All 36 of their high or critical package/version/CVE triples also appeared in the running filesystem exports. Original database and Mailpit scans used the running image archives directly.

- Web moved from nginx-unprivileged stable-alpine to a digest-pinned [Alpine 3.24](https://alpinelinux.org/releases/) runtime with nginx 1.30.9-r0 from its signed main repository. RC1 nginx findings included CVE-2026-113425, CVE-2026-121810, CVE-2026-123007 and CVE-2026-123633. The old image also included brotli-libs (CVE-2026-111497), XML processing and transfer tools. The slim runtime has 18 detected OS packages. Node 22, the build tools and node_modules stay in the build stage. Non-root nginx serves the SPA and proxies only /api/. The proxy replaces inbound forwarding addresses. Header, history fallback and one-year asset caching checks passed.
- App moved from Temurin 21 JRE Jammy to a pinned [Temurin Java 21 Alpine x64 runtime](https://adoptium.net/supported-platforms). The three highs were Ubuntu libc-bin, libc6 and locales for CVE-2026-136270. The runtime uses musl. No business code or framework versions changed. Trivy identified 73 OS packages and 118 JARs. The npm lockfile runtime dependency scan returned no matches. Development tooling was outside this runtime scan.
- PostgreSQL stays on 17.12. The Bookworm image carried libsqlite3-0 (CVE-2025-7458), libxml2 (CVE-2026-6653), zlib1g (CVE-2023-45853), and a Go stdlib match in gosu (CVE-2025-68121). Kerberos libraries contributed 56 high rows. Authentication adapters and utilities can be present without an active application path. No critical/high row identified the PostgreSQL server package itself. The first official 17-alpine trial still had 1 critical and 25 highs in gosu. The final build uses pinned 17-alpine3.24, updates OS packages at build time and removes the root-only privilege switch from the merged filesystem. The original base layer still contains that file. PostgreSQL starts as postgres with no Linux capabilities and requires a writable data volume.
- Mailpit remains demo-only on loopback with all capabilities dropped. Trivy lacked Alpine 3.25 lifecycle data for this image. Zero matches has limited assurance. Production uses no Mailpit, demo profile, demo users or database port. A separate production-mode build was checked locally with registration and capture off, verification and approval enabled, and successful operator login. No real SMTP relay was contacted. Supply relay credentials via a protected deployment secret provider and the SMTP override only when required. Compose environment values are accessible to Docker administrators.

All build bases are digest-pinned. Alpine repository updates and package retention can change future builds. Preserve the approved image digests and rescan each rebuild. App and web run with read-only roots, bounded temporary storage and no capabilities. All services have memory and PID limits and no-new-privileges. The database network is internal. Loopback HTTP is for evaluation only. Keep HTTPS termination, trusted proxy settings, secret rotation, capacity and backup retention under operations review.

## Data protection and rollback

The source system used PostgreSQL 17.12 Bookworm, en_US.utf8 with glibc collation 2.36, plpgsql only and successful Flyway entries through V10. A 121829-byte custom-format dump had SHA-256 `1680f0b8ad9c80802bf207effd6dd50211220f9d89813507e5dfec269dfe63a5`. The original remained online. Reconciliation checked 22 tables using row counts and ordered content checksums plus constraints and grants. Restores passed on the original base, the trial image and the hardened image. The restored application became healthy with no reconciliation differences. Rechecking the source also found no differences.

Alpine reported the same locale name with no glibc collation version. Review ordering and uniqueness on representative data before migration. Use only logical restore into a fresh, separately named volume with bootstrapped roles. Never attach the Bookworm data directory to Alpine. Roll back the local trial by stopping the RC2 project and using the untouched RC1 stack on port 8080. There is no automatic transfer of writes between stacks. For a future cutover, freeze writes, verify the final backup, reconcile and agree on post-cutover write recovery before switching.

## Limits

A zero scan covers recognized packages and advisories at the recorded time. It cannot prove the safety of compiled-in functionality, upstream binaries installed outside the package manager, application logic or future builds. The per-finding inventory describes possible exposure and vendor fix data. Function-level reachability and independent backport validation remain unconfirmed. No finding was waived. External security review, data rights, M11 human evaluation, finance approval, M12 private staging and operations acceptance remain pending.
