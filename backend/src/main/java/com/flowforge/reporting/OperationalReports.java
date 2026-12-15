package com.flowforge.reporting;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.flowforge.authorization.RecordAuthorization;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Repository;

@Repository
class OperationalReports {
    private static final String COHORT = """
            WITH cohort AS (
                SELECT q.id, q.requester_id, q.workflow_version_id, q.status, q.current_revision_no,
                       q.completed_at, d.code AS workflow, v.version_number,
                       r.submitted_at, COALESCE(r.submitted_at, q.created_at) AS cohort_at
                FROM flowforge.approval_request q
                LEFT JOIN flowforge.approval_request_revision r ON r.request_id = q.id AND r.revision_no = 1
                LEFT JOIN flowforge.workflow_version v ON v.id = q.workflow_version_id
                LEFT JOIN flowforge.workflow_definition d ON d.id = v.workflow_definition_id
                WHERE COALESCE(r.submitted_at, q.created_at) >= :startAt
                  AND COALESCE(r.submitted_at, q.created_at) < :endAt
                  AND (CAST(:workflow AS varchar) IS NULL OR COALESCE(d.code, q.draft_workflow_code) = :workflow)
                  AND (CAST(:department AS uuid) IS NULL OR EXISTS (
                      SELECT 1 FROM flowforge.purchase_department pd WHERE pd.request_id=q.id AND pd.department_id=:department
                  ))
                  AND (CAST(:version AS uuid) IS NULL OR q.workflow_version_id = :version)
                  AND (CAST(:status AS varchar) IS NULL OR q.status = :status)
                  AND (CAST(:stage AS uuid) IS NULL OR EXISTS (
                      SELECT 1 FROM flowforge.approval_task ft WHERE ft.request_id = q.id AND ft.workflow_stage_id = :stage
                  ))
            ), requests AS (
                SELECT * FROM cohort WHERE :allRecords OR (:requester AND requester_id = :actor)
            ), tasks AS (
                SELECT t.id, t.request_id, t.workflow_stage_id, c.workflow, c.workflow_version_id, c.version_number,
                       s.name, s.sequence_no, t.status, t.created_at, t.activated_at, t.due_at, a.decided_at,
                       t.status = 'OPEN' AND t.due_at <= :observedAt AS overdue,
                       t.due_at IS NOT NULL AND (a.decided_at IS NOT NULL OR
                           (t.status = 'OPEN' AND t.due_at <= :observedAt)) AS sla_eligible,
                       a.decided_at <= t.due_at AS on_time,
                       EXTRACT(epoch FROM a.decided_at - t.activated_at) AS decision_seconds
                FROM cohort c
                JOIN flowforge.approval_task t ON t.request_id = c.id
                JOIN flowforge.workflow_stage s ON s.id = t.workflow_stage_id
                LEFT JOIN flowforge.approval_decision a ON a.task_id = t.id
                WHERE (CAST(:stage AS uuid) IS NULL OR t.workflow_stage_id = :stage)
                  AND (:allRecords OR (:requester AND c.requester_id = :actor)
                    OR (:approver AND t.assignee_id = :actor
                        AND (t.status IN ('COMPLETED','SKIPPED') OR EXISTS (
                          SELECT 1 FROM flowforge.department_authorized_task allowed WHERE allowed.id=t.id
                        )) AND EXISTS (
                        SELECT 1 FROM flowforge.user_role ur WHERE ur.user_id = :actor AND ur.role_id = s.assignment_role_id
                    ) AND (CAST(:status AS varchar) IS NULL OR
                        (t.status = 'OPEN' AND t.revision_no = c.current_revision_no))))
            ), notices AS (
                SELECT n.* FROM flowforge.notification n JOIN cohort c ON c.id = n.request_id
                WHERE (:allRecords OR (n.recipient_id = :actor AND (
                    (:requester AND c.requester_id = :actor) OR (:approver AND EXISTS (
                        SELECT 1 FROM tasks own_task WHERE own_task.request_id = c.id AND own_task.status = 'OPEN'
                    ))
                )))
                  AND (CAST(:stage AS uuid) IS NULL OR EXISTS (
                    SELECT 1 FROM flowforge.approval_task nt WHERE nt.id = n.task_id AND nt.workflow_stage_id = :stage
                  ))
            )
            """;

    private static final String SLA = """
            count(*) FILTER (WHERE sla_eligible) AS "slaEligible",
            count(*) FILTER (WHERE sla_eligible AND on_time) AS "slaOnTime",
            count(*) FILTER (WHERE overdue) AS "overdueTasks",
            round(100.0 * count(*) FILTER (WHERE sla_eligible AND on_time) /
                  nullif(count(*) FILTER (WHERE sla_eligible), 0), 2) AS "slaCompliancePercent"
            """;

    private static final String LEAD = """
            count(lead) AS "completedWithDuration",
            min(lead) AS "minimumSeconds", max(lead) AS "maximumSeconds", avg(lead) AS "meanSeconds",
            percentile_cont(0.50) WITHIN GROUP (ORDER BY lead) AS "medianSeconds",
            percentile_cont(0.90) WITHIN GROUP (ORDER BY lead) AS "p90Seconds",
            percentile_cont(0.95) WITHIN GROUP (ORDER BY lead) AS "p95Seconds"
            """;

    private static final String STAGE = """
            , stage_metrics AS (
                SELECT workflow, workflow_version_id AS "workflowVersionId", version_number AS "versionNumber",
                       workflow_stage_id AS "stageId", name AS stage, sequence_no AS sequence,
                       count(*) FILTER (WHERE activated_at IS NOT NULL OR status IN ('OPEN', 'COMPLETED')) AS "activatedTasks",
                       count(*) FILTER (WHERE decided_at IS NOT NULL) AS "completedTasks",
                       count(*) FILTER (WHERE status = 'OPEN') AS "activeTasks",
                       count(*) FILTER (WHERE status IN ('WAITING', 'OPEN')) AS "pendingTasks",
                       avg(EXTRACT(epoch FROM activated_at - created_at)) AS "meanPreActivationSeconds",
                       avg(EXTRACT(epoch FROM :observedAt - activated_at)) FILTER (WHERE status = 'OPEN') AS "meanOpenAgeSeconds",
                       avg(EXTRACT(epoch FROM :observedAt - created_at)) FILTER (WHERE status = 'WAITING') AS "meanWaitingAgeSeconds",
                       count(decision_seconds) AS "decisionsWithDuration",
                       avg(decision_seconds) AS "meanDecisionSeconds",
                       percentile_cont(0.50) WITHIN GROUP (ORDER BY decision_seconds) AS "medianDecisionSeconds",
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY decision_seconds) AS "p95DecisionSeconds",
                       %s
                FROM tasks GROUP BY workflow, workflow_version_id, version_number, workflow_stage_id, name, sequence_no
            )
            """.formatted(SLA);

    enum View {
        SUMMARY("""
                , counts AS (
                    SELECT count(*) FILTER (WHERE status <> 'DRAFT') AS submitted,
                           count(*) FILTER (WHERE status = 'DRAFT') AS drafts,
                           count(*) FILTER (WHERE status = 'PENDING_APPROVAL') AS in_progress,
                           count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                           count(*) FILTER (WHERE status = 'REJECTED') AS rejected,
                           count(*) FILTER (WHERE status = 'RETURNED_FOR_CORRECTION') AS returned,
                           count(*) FILTER (WHERE EXISTS (
                               SELECT 1 FROM flowforge.approval_task t
                               JOIN flowforge.approval_decision a ON a.task_id = t.id
                               WHERE t.request_id = requests.id AND a.decision = 'RETURN_FOR_CORRECTION'
                           )) AS corrected
                    FROM requests
                ), task_counts AS (
                    SELECT count(*) FILTER (WHERE status = 'OPEN') AS "activeTasks",
                           count(*) FILTER (WHERE status IN ('OPEN','WAITING')) AS "pendingTasks",
                           (SELECT count(*) FROM flowforge.approval_sla_occurrence e JOIN tasks t ON t.id = e.task_id
                            WHERE e.kind = 'BREACH') AS "slaBreachCount",
                           %s
                    FROM tasks
                )
                SELECT submitted AS "totalSubmitted", drafts, in_progress AS "inProgress", approved, rejected,
                       returned AS "returnedForCorrection", corrected AS "everReturned",
                       round(100.0 * (approved + rejected) / nullif(submitted, 0), 2) AS "completionPercent",
                       round(100.0 * approved / nullif(approved + rejected, 0), 2) AS "approvalPercent",
                       round(100.0 * rejected / nullif(approved + rejected, 0), 2) AS "rejectionPercent",
                       round(100.0 * corrected / nullif(submitted, 0), 2) AS "correctionPercent",
                       (SELECT count(*) FROM notices) AS "notificationCount",
                       (SELECT count(*) FROM notices WHERE read_at IS NULL) AS "unreadNotifications",
                       task_counts.*
                FROM counts CROSS JOIN task_counts
                """.formatted(SLA)),
        TRENDS("""
                , trend AS (
                    SELECT (cohort_at AT TIME ZONE 'UTC')::date AS day,
                           count(*) FILTER (WHERE status <> 'DRAFT') AS submitted,
                           count(*) FILTER (WHERE status = 'DRAFT') AS drafts,
                           count(*) FILTER (WHERE status IN ('APPROVED','REJECTED')) AS completed
                    FROM requests GROUP BY 1
                ), completions AS (
                    SELECT (completed_at AT TIME ZONE 'UTC')::date AS day, count(*) AS completed
                    FROM requests WHERE completed_at IS NOT NULL GROUP BY 1
                )
                SELECT days.day::date AS day, coalesce(t.submitted, 0) AS submitted, coalesce(t.drafts, 0) AS drafts,
                       coalesce(t.completed, 0) AS "completedFromSubmissions",
                       coalesce(c.completed, 0) AS "completedOnDayInCohort"
                FROM generate_series(CAST(:startDay AS date), CAST(:endDay AS date) - 1, interval '1 day') AS days(day)
                LEFT JOIN trend t ON t.day = days.day::date
                LEFT JOIN completions c ON c.day = days.day::date ORDER BY days.day
                """),
        DURATIONS("""
                , lengths AS (
                    SELECT EXTRACT(epoch FROM completed_at - submitted_at) AS lead, status,
                           EXTRACT(epoch FROM :observedAt - submitted_at) AS age FROM requests
                    WHERE status <> 'DRAFT'
                ), correction AS (
                    SELECT EXTRACT(epoch FROM r.submitted_at - a.decided_at) AS elapsed
                    FROM requests q JOIN flowforge.approval_task t ON t.request_id = q.id
                    JOIN flowforge.approval_decision a ON a.task_id = t.id AND a.decision = 'RETURN_FOR_CORRECTION'
                    JOIN flowforge.approval_request_revision r ON r.request_id = q.id AND r.revision_no = t.revision_no + 1
                )
                SELECT %s,
                       count(*) FILTER (WHERE status IN ('PENDING_APPROVAL','RETURNED_FOR_CORRECTION')) AS "incompleteCount",
                       avg(age) FILTER (WHERE status IN ('PENDING_APPROVAL','RETURNED_FOR_CORRECTION')) AS "meanIncompleteAgeSeconds",
                       (SELECT count(*) FROM correction) AS "closedCorrectionCycles",
                       (SELECT avg(elapsed) FROM correction) AS "meanCorrectionSeconds"
                FROM lengths
                """.formatted(LEAD)),
        STAGES(STAGE + " SELECT * FROM stage_metrics ORDER BY workflow, \"versionNumber\", sequence"),
        SLA_COMPLIANCE("SELECT " + SLA + """
                , (SELECT count(*) FROM flowforge.approval_sla_occurrence e JOIN tasks t ON t.id = e.task_id
                   WHERE e.kind = 'BREACH') AS "slaBreachCount"
                FROM tasks
                """),
        VERSIONS("""
                , lengths AS (
                    SELECT workflow, workflow_version_id, version_number, status,
                           EXTRACT(epoch FROM completed_at - submitted_at) AS lead
                    FROM requests WHERE workflow_version_id IS NOT NULL
                )
                SELECT workflow, workflow_version_id AS "workflowVersionId", version_number AS "versionNumber",
                       count(*) AS submitted, count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                       count(*) FILTER (WHERE status = 'REJECTED') AS rejected, %s
                FROM lengths GROUP BY workflow, workflow_version_id, version_number ORDER BY workflow, version_number
                """.formatted(LEAD)),
        BOTTLENECKS(STAGE + """
                SELECT *, round(100.0 * "overdueTasks" / nullif("activeTasks",0), 2) AS "openOverduePercent"
                FROM stage_metrics WHERE "decisionsWithDuration" > 0 OR "overdueTasks" > 0
                ORDER BY "openOverduePercent" DESC NULLS LAST, "p95DecisionSeconds" DESC NULLS LAST,
                         workflow, "versionNumber", sequence LIMIT 50
                """),
        NOTIFICATIONS("""
                SELECT purpose, count(*) AS total, count(*) FILTER (WHERE read_at IS NULL) AS unread
                FROM notices GROUP BY purpose ORDER BY purpose
                """);

        private final String sql;

        View(String sql) {
            this.sql = sql;
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final RecordAuthorization authorization;
    private final MeterRegistry meters;
    private final Clock clock;

    OperationalReports(NamedParameterJdbcTemplate jdbc, RecordAuthorization authorization, MeterRegistry meters,
                       Clock clock) {
        this.jdbc = jdbc;
        this.authorization = authorization;
        this.meters = meters;
        this.clock = clock;
    }

    List<Map<String, Object>> run(View view, ReportFilter raw, Authentication actor) {
        var filter = raw.resolve(clock);
        var scope = authorization.requestScope(actor);
        boolean operator = scope.auditor() || authorization.canManageWorkflows(actor);
        var params = new MapSqlParameterSource()
                .addValue("startAt", filter.startDate().atStartOfDay().atOffset(ZoneOffset.UTC))
                .addValue("endAt", filter.endDate().atStartOfDay().atOffset(ZoneOffset.UTC))
                .addValue("startDay", filter.startDate()).addValue("endDay", filter.endDate())
                .addValue("department", filter.departmentId()).addValue("workflow", filter.workflow()).addValue("version", filter.workflowVersion())
                .addValue("status", filter.status() == null ? null : filter.status().name()).addValue("stage", filter.stage())
                .addValue("allRecords", operator).addValue("actor", scope.user()).addValue("requester", scope.requester())
                .addValue("approver", scope.approver())
                .addValue("observedAt", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        return meters.timer("flowforge.reporting.query", "view", view.name())
                .record(() -> jdbc.queryForList(COHORT + " " + view.sql, params));
    }
}
