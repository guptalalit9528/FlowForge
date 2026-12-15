# Independent security review · RC2

**Pending.** Obtain written authorization defining the exact revision, isolated target, test accounts, allowed actions, time window, stop conditions and private reporting contact. Use synthetic records only. Stop on unexpected real data or service disruption.

- [ ] Record the commit, source fingerprint, image identities and environment. Review the [scan findings](container_scan.md) and document disposition, owner and retest date.
- [ ] Check registration, email verification, password recovery, session expiry, logout and revocation against the [identity design](authentication_design.md). Review key storage and rotation.
- [ ] Use the [permissions matrix](role_permission_matrix.md) to confirm department isolation, role changes, separation of duties, self-approval prevention and report visibility.
- [ ] Review validation, transaction boundaries, duplicate submission handling, concurrent decisions, policy versioning and audit completeness.
- [ ] Check browser and API transport controls, cookie settings, origin restrictions, secret redaction, least-privilege database access and backup handling. Confirm demo settings stay isolated.
- [ ] Review repository contents and history, CI permissions, dependency provenance, image findings, data minimization and retention with the owner.
- [ ] Deliver sanitized evidence privately with scope, exclusions, severity, impact, remediation owner and retest status. Record reviewer identity, date and residual risks. Obtain separate owner and operations decisions.
