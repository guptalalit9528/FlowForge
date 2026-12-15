# FlowForge v0.1.0-rc.1

Proposed local release candidate for synthetic evaluation. The annotated tag should point to the reviewed initial commit. No remote publication or production approval is implied.

## Verification

Run `python -B backend/scripts/release-fingerprint.py` from the root. The [manifest](../reports/verification/release-candidate/source.sha256) covers 151 code, test and build files. Its SHA-256 is `259eae0489227520fcc46ad853e4d813281d0aa389a1020ec3830b04ef8edc04`. Documentation, screenshots, baseline data, runtime images and database state are outside this fingerprint.

| Check | Recorded RC1 evidence |
| --- | --- |
| Backend | 32 unit tests passed. The integration suite passed against native PostgreSQL and Testcontainers. |
| Web | 14 tests passed. Lint, type checking and production build passed. |
| Browser | Six Playwright specs passed in separate runs. |
| Synthetic routing | Seven purchase scripts and 30 department cases passed across ten departments. |
| Study preparation | Five measurement checks and 15 scenario previews. No participant observations. |

The portfolio review reran the fingerprint and the 14 web tests. Other results summarize the private RC1 verification record. They do not represent fresh CI on the proposed tag.

## Release conditions

Use the [isolated walkthrough](local_release_demo.md). Review the [image findings](container_scan.md) before use. External security review, owner acceptance, M11 consent and participant runs, finance validation, M12 private staging and operations sign-off remain pending. No efficiency gain or financial return has been established.
