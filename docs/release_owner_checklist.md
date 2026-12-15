# RC2 owner actions · all pending

Keep acceptance records private. Record the owner, date and evidence for each decision. No automated test completes an approval below.

## Before the controlled study

- [ ] **Owner walkthrough.** Follow the [local demo guide](local_release_demo.md). Try a correction, a rejection and a department transfer on disposable fixtures. Sign the user acceptance record or list blocking defects.
- [ ] **Supervisor and institution.** Obtain written approval for the purpose, recruitment, role assignment, consent, withdrawal, privacy, retention, exclusion rules and analysis. Have a second reviewer approve the 15-case answer key and the common reminder timing.
- [ ] **Study environment.** Prepare a separate private database. Run `python -B backend/scripts/release-fingerprint.py` from the root and retain the manifest hash. Record the study database's published policy UUID, version, checksum, role roster and SLA/reminder settings. Use one fixed department and the same people for matching roles. Use distinct individual credentials. Keep the identity operator and mailbox under coordinator control. Freeze policy, timing and permissions across both arms.
- [ ] **Consent.** Obtain opt-in consent before participation, with separate recording permission. Share the withdrawal contact and destruction date. Keep participant mappings and consent forms separate from pseudonymous data.
- [ ] **Practice.** Run an excluded practice pair. Verify the timer, role cards, accessible devices, reminder checkpoint, notifications and correction restart. Resolve discrepancies before collecting data.

## M11 measurements and finance

- [ ] **Schedule.** Pre-record randomized order within team blocks and balance the four pack/order combinations from the private experiment execution guide. Assign common cluster IDs where participants overlap.
- [ ] **Collect 15 matched pairs.** Complete one manual and one FlowForge run per scenario, 30 planned measured runs. Use the same amount, policy, staff, workload and equipment for each pair. Keep pack A and B separate. Record active time, waiting, actual route, corrections, follow-ups, outcomes, audit completeness, feedback and deviations using a private copy of the template. Keep incomplete runs and apply only approved exclusion rules.
- [ ] **Validate.** In the separate private research workspace, run the commands below on the private file. Reconcile errors and warnings with observer notes, paired IDs, timestamps, decision history and reminder evidence. Do not substitute software-test records.
- [ ] **Analyze.** After validation, review the paired analysis, missingness, overlapping teams and sensitivity to exclusions. Retain the frozen input and output privately. Report limitations of the exploratory sample.
- [ ] **Finance.** Obtain signed inputs, currency, period, workload, labor rate, implementation and maintenance costs and realization assumptions. Otherwise label each scenario hypothetical and keep observed savings claims out of the manuscript.

```powershell
python experiments/validate_measurements.py C:/private/flowforge-observations.csv
python analysis/controlled_experiment_analysis.py C:/private/flowforge-observations.csv --output C:/private/paired-results.json
```

## M12 and publication

- [ ] **Independent review.** Arrange an authorized security review, authenticated image scans, dependency recheck and retest of material findings. Document outstanding risk acceptance.
- [ ] **Private staging.** Follow the private staging procedure held by the operator using a dedicated private Linux host, independent secrets, least-privileged DB roles and no demo overlay. Check migrations, health, backup/restore, rollback and monitoring.
- [ ] **SMTP.** Approve a production relay and sender, require TLS, verify delivery and recovery to authorized test recipients, then approve registration and directory visibility explicitly.
- [ ] **HTTPS.** Configure trusted DNS, reverse proxy and certificate renewal. Validate HTTPS redirects, secure cookies, origin, ingress restrictions and throttling.
- [ ] **Operations sign-off.** Obtain dated owner approval for availability, incident contacts, logging, retention, session revocation, recovery targets and the deployment or rollback decision.
- [ ] **GitHub.** Obtain explicit publication approval. Review licenses and remove secrets, private evidence, datasets and participant materials from the proposed public history. Review the final diff before creating and publishing the approved revision.
- [ ] **Final manuscript.** Incorporate validated study data, approved or hypothetical financial scenarios, limitations, traceable references and the release revision. Obtain supervisor approval before submission.
