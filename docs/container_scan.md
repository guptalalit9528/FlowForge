# RC1 container review · 15 December 2026

**Open findings. Hold deployment for triage.** Docker Scout required authentication. Trivy 0.77.0 completed vulnerability scans with its database updated 2026-12-15 13:08:55 UTC and the Java database available. Counts include unfixed findings. A package affected by several vulnerabilities contributes several rows. One vulnerability may affect multiple packages.

| Local target | Critical | High | Medium | Low | Unknown | Distinct IDs |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Web | 5 | 28 | 30 | 57 | 0 | 81 |
| App | 0 | 3 | 165 | 29 | 0 | 90 |
| PostgreSQL | 4 | 126 | 280 | 215 | 79 | 291 |
| Mailpit (demo only) | 0 | 0 | 0 | 0 | 0 | 0 |

## Scope and reproduction

The local web and app builds had superseded the images behind running containers (original image IDs starting f296cb2a6e2d and a525b988209a). Trivy scanned the current Docker tags. Supplemental rootfs scans of selected regular files from the running containers returned the same severity totals. These exports omit mounts, symlinks and some paths. They cannot establish image identity or complete coverage of the original layers. The database and mail images were saved from the local Docker store and scanned as archives. The app scan included Ubuntu and 118 JAR packages.

| Target | Docker image ID or pinned manifest (SHA-256) |
| --- | --- |
| flowforge-demo1412-web | ca39f2eead15beb3f1d4d9bb547ddcf003407dc71cd2173618e6bc303bccc5cc |
| flowforge-demo1412-app | 21082b46d8b3553492202e055265a6f1fb8420526a0bd8efc1725540163d6eff |
| postgres:17.12-bookworm | 1eff563f6c868b9b433566e9f3cf6e5c79fbd3b95bf70ec7277d376cdbfc50d7 |
| axllent/mailpit | 1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721 |

Run in a new private working directory with Trivy on PATH. Check image IDs first. A newer database or rebuilt tag can change results.

```powershell
trivy --version
docker image inspect --format '{{.Id}}' flowforge-demo1412-web flowforge-demo1412-app postgres:17.12-bookworm axllent/mailpit@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721
trivy image --image-src docker --scanners vuln --format json --output web-tag.json flowforge-demo1412-web
trivy image --image-src docker --scanners vuln --format json --output app-tag.json flowforge-demo1412-app
docker image save -o db.tar postgres:17.12-bookworm
docker image save -o mailpit.tar axllent/mailpit@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721
trivy image --input db.tar --scanners vuln --format json --output db.json
trivy image --input mailpit.tar --scanners vuln --format json --output mailpit.json
```

## Triage priorities

- Web has four critical nginx findings including CVE-2026-113425 and one in brotli-libs (CVE-2026-111497). Trivy lists 1.30.7-r0 and 1.2.1-r0 respectively as fixes.
- Database image findings include libsqlite3-0, libxml2, zlib1g and Go stdlib. Check vendor status and runtime use for each. Three critical rows lack a listed fix. Review all unknowns separately.
- All three high app rows refer to CVE-2026-136270 in libc6, libc-bin and locales. Trivy lists 2.35-0ubuntu3.19.
- Obtain approval for a separate rebuild with patched bases, retest, rescan the exact deployment digests and record any residual risk owner and expiry. RC1 remains frozen. Trivy warned that Mailpit's Alpine 3.25 was absent from its end-of-life list. Its zero count requires caution. Trivy also used other vendors' severity ratings for some findings. Package matches alone establish neither exploitability nor safety. Scanner coverage excludes application authorization logic, operational controls and independent review.
