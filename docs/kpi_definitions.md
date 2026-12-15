# KPI definitions

## Integrated KPI definitions for the controlled study

| KPI | Definition | Data source | Unit | Baseline | Proposed target | Procedure | Limitation |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Approval lead time | Final decision − valid submission | Case events | Hours | Manual arm; historical span reported separately | Lower median; owner sets meaningful difference | Report p50/p90/p95 and censoring | Calendar time may include off-hours |
| Active handling | Sum actor work intervals per case | Timed worksheet and activity sampling | Person-min | Manual arm | Lower without decision quality loss | Collect multitasking and idle intervals; count multiple actors separately | Observer and self-report bias |
| Stage waiting | First work start − valid assignment | Task timeline and work-start record | Hours | Manual arm by stage | Lower median for matched stages | Record each revision/assignment separately | Needs real work-start capture |
| Manual follow-ups | Count human status/reminder contacts per case | Contact diary and logs | Contacts/case | Manual arm | Lower | Apply pre-agreed categories and dedupe contacts | Incomplete off-channel capture |
| Handoffs | Count ownership transfers between actors | Route and assignment events | Transfers/case | Manual arm | Explain any change | Exclude automated status messages | More handoffs can reflect policy |
| Routing correctness | Exact expected stage and assignee sequences / adjudicated cases | Owner oracle and traces | Percent | Manual arm; engine fixtures | 100% on approved test matrix | Freeze oracle before testing | Limited fixture coverage |
| Invalid transitions | Invalid transition commits / injected invalid commands | API, database and journal | Percent | No historical basis | 0% | Check database, audit and outbox state after rejection | Only tested transitions covered |
| Retry prevention | Replays with no extra side effects / replay attempts | Client and database logs | Percent | Manual duplicate observations separate | 100% on retry fixtures | Repeat same key and conflicting payload | Does not measure business duplicate detection |
| Data entry errors | Cases with adjudicated input error / cases checked | Case forms and blinded review | Percent | Manual arm | Lower or no degradation | Use same rubric and blind reviewer when possible | Instrumentation may change discovery |
| SLA compliance | Eligible tasks decided by due timestamp / tasks due in cohort | Assignment, due, decision records | Percent | Manual arm under identical clock | Owner-defined after baseline | Freeze clock and compare right-censored tasks separately | Selection and clock effects |
| Audit completeness | Required event/attribute instances present / required instances | Oracle checklist and audit table | Percent | Manual record completeness | 100% in acceptance fixtures | Read expected actor, time, policy, action and correlation | Completeness differs from tamper resistance |
| API latency | Quantiles of server response duration | Load runner and telemetry | ms | Initial controlled run | p95 <500 ms at agreed CRUD pilot load | Fix endpoint mix, hardware, warmup and concurrency | Depends on instrumentation and environment |
| Throughput | Successful completed requests / measured seconds | Load runner | Requests/s | Initial controlled run | Meet agreed peak demand within error/latency budget | Report sustained rate, error and saturation | Synthetic workload may be unrepresentative |
| Concurrent decision correctness | Races with one committed transition and coherent side effects / races | Race harness and DB | Percent | No historical basis | 100% on race fixtures | Synchronize clients and verify state after each race | Rare interleavings need repetition |
| Satisfaction | Median and distribution of comparable 1–5 item ratings | Anonymous survey | Likert points | Manual arm | Owner sets threshold after baseline | Same instrument after each arm; report response rate | Novelty, order and nonresponse |
| Operational cost | Hosting plus maintenance plus other approved recurring costs | Invoices and approved time rates | Currency/month | Current recurring process costs when available | Budget approved by owner | Document cost owner and incremental scope | Allocation and utilization uncertainty |

All thresholds are proposed pending owner review and measurement. The prior definitions below remain as historical planning context.

All KPIs require a fixed request-type cohort, time window, inclusion rule, timezone basis, and data-quality check. Historical BPI baselines are comparative context only and are not targets for a different organization.

| KPI | Definition | Required fields | Segment / caveat |
|---|---|---|---|
| Approval completion elapsed time | Terminal decision timestamp − request submission timestamp | Submitted time, terminal state/time | Report median, P90, P95; calendar elapsed time, not labor |
| Stage waiting time | Task decision timestamp − task assignment/availability timestamp | Task created/assigned, decision times | Separate from active effort; segment by stage and outcome |
| Active manual processing time | Sum of measured human work intervals for a request | Start/stop measurement or validated time study | Never infer from event gaps; sampling method required |
| Manual follow-ups per request | Count of human-initiated reminders/follow-up contacts before terminal state | Contact type, actor, request ID, timestamp | Distinguish automated reminders from human contacts |
| Overdue request rate | Requests beyond a defined SLA deadline / requests with an applicable due date | SLA version, due date, terminal/open state | SLA clock and calendar must be explicit |
| Routing correctness | Requests whose assigned sequence/approver matches owner-approved policy / reviewed requests | Policy version, route snapshot, adjudicated expected route | Measure false-positive and false-negative route errors |
| Duplicate prevention | Replayed/duplicate submissions prevented / confirmed duplicate attempts | Idempotency key, duplicate adjudication | Track false positives; business duplicates distinct from transport retries |
| Concurrency correctness | Decisions with exactly one committed result per task under simultaneous attempts | Task version, requests, audit | Synthetic/integration KPI; target exactly one commit |
| API p95 latency | 95th percentile server response time for named endpoint | Request telemetry, status, duration | Report load, hardware, and errors |
| Throughput | Successful requests or decisions per second at stated concurrency | Server telemetry | Performance test, not historical process log metric |
| Audit completeness | Required material actions with actor/time/entity/action/correlation/version / all material actions | Audit event and source action | Target 100% in controlled tests; audit log is evidence |
| Operational cost | Observed run and support cost over period | Cloud/infra, support, licensing | Currency and allocation method required |
| Productivity value | (Manual active minutes − automated active minutes) × requests × loaded hourly cost | Measured time, volume, approved cost | Capacity value; not necessarily cash savings |

## Historical baseline metrics currently available

`reports/baseline_metrics.csv` contains case/event counts, historical median/P90/P95/mean case elapsed duration, variant counts, repeated-activity case counts, and resource cardinality for the five logs. These are historical descriptive values; labels are defined in `reports/06_exploratory_data_analysis.md`.

## Proposed targets

No time or cost reduction target is assigned from the public benchmark. For a controlled correctness test, set routing correctness and audit completeness acceptance targets with the process owner before pilot. Concurrency correctness should require exactly one successful decision under competing writes. Numeric latency targets are proposed in NFRs and must be measured on a named environment.

## Operational reporting rules

Reports group purchase requests by first submission time. Drafts use creation time. Filters use UTC dates with an inclusive start and exclusive end, and status reflects the current state at query time. When a stage is selected, the request cohort contains requests that had a task at that stage. Stage metrics use tasks from all revisions in the selected cohort; a task belongs to the policy version under which it was created.

| Metric | Included population and denominator |
| --- | --- |
| Completion rate | Approved plus rejected, divided by submitted purchases |
| Approval and rejection rates | Each terminal outcome divided by approved plus rejected |
| Correction rate | Requests with at least one recorded return decision, divided by submitted purchases |
| Pending tasks | Open and waiting tasks. Overdue tasks are a subset of open tasks. |
| SLA compliance | On-time decisions divided by tasks with due dates that were decided or are open and due. Skipped tasks and open tasks before the deadline are outside this denominator. |
| SLA breach count | Distinct task breach occurrences recorded by the scheduler. Open overdue counts are computed directly from due dates. |
| Completed lead time | Terminal completion minus original submission. Includes time spent in all correction cycles. |
| Incomplete age | Time from original submission to observation for pending and returned requests. Displayed separately from completed lead time. |
| Stage elapsed time | Task activation to decision. Records with missing activation timestamps are excluded from elapsed statistics and counted separately through the duration denominator. Time before activation and current open/waiting ages are reported separately. |
| Closed correction duration | Resubmission time minus the previous revision's return decision time. A return with no resubmission has no completed correction duration. |
| Potential bottlenecks | Stage groups ordered by observed open overdue share and P95 decision duration. These are descriptive signals. |

Duration reports use calendar seconds and PostgreSQL continuous percentiles. Empty samples return null statistics and zero counts, with null rates when a denominator is zero. The day-by-day report shows eventual completions from each submission day and calendar-day completions within the selected submission cohort.
