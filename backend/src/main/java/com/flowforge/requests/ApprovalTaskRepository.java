package com.flowforge.requests;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.flowforge.common.web.ApiFailure;
import com.flowforge.requests.PurchaseViews.Decision;
import com.flowforge.requests.PurchaseViews.Task;
import com.flowforge.workflow.PurchaseRouting.Stage;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ApprovalTaskRepository {
    record Assignment(UUID taskId, UUID assigneeId) {}

    record Waiting(UUID id, UUID roleId, UUID fixed, UUID preferred, Integer slaSeconds, UUID departmentId) {}

    private static final String TASK = """
            SELECT t.*, s.sequence_no, s.name, r.code AS role, d.id AS decision_id,
                   d.actor_id, d.decision, d.comment, d.decided_at, pd.name department_name,
                   rev.submitted_at,rev.payload_json->>'purpose' purpose,(rev.payload_json->>'amount')::numeric amount
            FROM flowforge.approval_task t
            JOIN flowforge.workflow_stage s ON s.id = t.workflow_stage_id
            JOIN flowforge.app_role r ON r.id = s.assignment_role_id
            LEFT JOIN flowforge.approval_decision d ON d.task_id = t.id
            LEFT JOIN flowforge.purchase_department pd ON pd.request_id=t.request_id
            LEFT JOIN flowforge.approval_request_revision rev ON rev.request_id=t.request_id AND rev.revision_no=t.revision_no
            """;

    private final JdbcTemplate jdbc;

    ApprovalTaskRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Assignment createWaiting(UUID request, UUID version, int revision, UUID requester, Stage stage, UUID snapshot) {
        UUID target=switch(stage.scope()) {
            case SAME_DEPARTMENT -> snapshot;
            case SPECIFIC_DEPARTMENT -> stage.departmentId();
            case ORGANIZATION_WIDE -> null;
        };
        if(target==null && stage.scope()!=com.flowforge.workflow.PurchasePolicy.Scope.ORGANIZATION_WIDE)
            throw new ApiFailure(HttpStatus.CONFLICT,"DEPARTMENT_REQUIRED","An approved department is required for this workflow.");
        UUID task = UUID.randomUUID();
        UUID assignee = eligibleAssignee(requester, stage.roleId(), stage.assignmentUserId(), target);
        jdbc.update("""
                INSERT INTO flowforge.approval_task
                    (id, request_id, revision_no, workflow_version_id, workflow_stage_id, assignee_id, status, assignment_scope, required_department_id)
                VALUES (?, ?, ?, ?, ?, ?, 'WAITING',?,?)
                """, task, request, revision, version, stage.stageId(), assignee,stage.scope().name(),target);
        return new Assignment(task, assignee);
    }

    void activate(UUID task, UUID assignee, Integer slaSeconds) {
        jdbc.update("""
                UPDATE flowforge.approval_task SET status = 'OPEN', assignee_id = ?, activated_at = stamp.at,
                    due_at = stamp.at + make_interval(secs => CAST(? AS double precision)), version = version + 1
                FROM (SELECT clock_timestamp() AS at) stamp WHERE id = ? AND status = 'WAITING'
                """, assignee, slaSeconds, task);
    }

    UUID eligibleAssignee(UUID requester, UUID role, UUID fixed, UUID department) {
        if(department!=null && jdbc.queryForList(
                "SELECT id FROM flowforge.department WHERE id=? AND active FOR SHARE",department).isEmpty())
            throw new ApiFailure(HttpStatus.CONFLICT,"DEPARTMENT_INACTIVE","A required approval department is inactive.");
        UUID selected=candidate(requester,role,fixed,department,true).orElseThrow(() -> new ApiFailure(HttpStatus.CONFLICT, "NO_ELIGIBLE_APPROVER",
                        "A required stage has no enabled eligible approver other than the requester."));
        lockDepartment(selected);
        return selected;
    }

    Optional<UUID> candidate(UUID requester, UUID role, UUID fixed, UUID department, boolean lock) {
        return jdbc.query("""
                SELECT u.id FROM flowforge.app_user u
                JOIN flowforge.user_role sr ON sr.user_id = u.id AND sr.role_id = ?
                JOIN flowforge.user_role ur ON ur.user_id = u.id
                JOIN flowforge.app_role r ON r.id = ur.role_id AND r.code = 'APPROVER'
                WHERE u.enabled AND u.id <> ? AND (CAST(? AS uuid) IS NULL OR u.id = ?)
                AND (CAST(? AS uuid) IS NULL OR u.department_id=?)
                AND (u.department_id IS NULL OR EXISTS (SELECT 1 FROM flowforge.department d
                    WHERE d.id=u.department_id AND d.active))
                ORDER BY u.email, u.id LIMIT 1
                """+(lock ? " FOR SHARE OF u" : ""), (rs, row) -> rs.getObject(1, UUID.class), role, requester, fixed, fixed, department,department)
                .stream().findFirst();
    }

    void lockDepartment(UUID user) {
        var active=jdbc.query("""
                SELECT d.active FROM flowforge.department d JOIN flowforge.app_user u ON u.department_id=d.id
                WHERE u.id=? FOR SHARE OF d
                """,(rs,n)->rs.getBoolean(1),user);
        if(active.contains(false)) throw new ApiFailure(HttpStatus.CONFLICT,"DEPARTMENT_INACTIVE","Department is inactive.");
    }

    List<Task> history(UUID request, int size, long offset) {
        return jdbc.query(TASK + """
                WHERE t.request_id = ? ORDER BY t.revision_no, s.sequence_no LIMIT ? OFFSET ?
                """, this::task, request, size, offset);
    }

    Optional<Task> find(UUID task) {
        return jdbc.query(TASK + " WHERE t.id = ?", this::task, task).stream().findFirst();
    }

    Optional<UUID> requestOf(UUID task) {
        return jdbc.query("SELECT request_id FROM flowforge.approval_task WHERE id = ?",
                (rs, row) -> rs.getObject(1, UUID.class), task).stream().findFirst();
    }

    List<Task> inbox(UUID actor, int size, long offset) {
        return jdbc.query(TASK + """
                JOIN flowforge.approval_request q ON q.id = t.request_id AND q.current_revision_no = t.revision_no
                JOIN flowforge.user_role ur ON ur.user_id = t.assignee_id AND ur.role_id = s.assignment_role_id
                WHERE t.assignee_id = ? AND t.status = 'OPEN' AND q.status = 'PENDING_APPROVAL'
                AND EXISTS(SELECT 1 FROM flowforge.department_authorized_task a WHERE a.id=t.id)
                AND q.requester_id <> t.assignee_id
                ORDER BY t.due_at NULLS LAST, t.created_at, t.id LIMIT ? OFFSET ?
                """, this::task, actor, size, offset);
    }

    List<Task> decisions(UUID actor, int size, long offset) {
        return jdbc.query(TASK + """
                JOIN flowforge.user_role ur ON ur.user_id = t.assignee_id AND ur.role_id = s.assignment_role_id
                WHERE t.assignee_id = ? AND d.actor_id = t.assignee_id
                ORDER BY d.decided_at DESC, t.id DESC LIMIT ? OFFSET ?
                """, this::task, actor, size, offset);
    }

    Optional<Waiting> nextWaiting(UUID request, int revision) {
        return jdbc.query("""
                SELECT t.id, s.assignment_role_id, s.assignment_user_id, t.assignee_id, s.sla_duration_seconds,t.required_department_id
                FROM flowforge.approval_task t JOIN flowforge.workflow_stage s ON s.id = t.workflow_stage_id
                WHERE t.request_id = ? AND t.revision_no = ? AND t.status = 'WAITING'
                ORDER BY s.sequence_no LIMIT 1
                """, (rs, row) -> new Waiting(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getObject(5, Integer.class),rs.getObject(6,UUID.class)),
                request, revision).stream().findFirst();
    }

    UUID decide(UUID task, UUID actor, String decision, String comment) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO flowforge.approval_decision (id, task_id, actor_id, decision, comment, decided_at)
                VALUES (?, ?, ?, ?, ?, clock_timestamp())
                """, id, task, actor, decision, comment);
        jdbc.update("""
                UPDATE flowforge.approval_task SET status = 'COMPLETED', completed_at = clock_timestamp(),
                    version = version + 1 WHERE id = ? AND status = 'OPEN'
                """, task);
        return id;
    }

    void skipWaiting(UUID request, int revision) {
        jdbc.update("""
                UPDATE flowforge.approval_task SET status = 'SKIPPED', completed_at = clock_timestamp(),
                    version = version + 1 WHERE request_id = ? AND revision_no = ? AND status = 'WAITING'
                """, request, revision);
    }

    private Task task(ResultSet rs, int row) throws SQLException {
        UUID decisionId = rs.getObject("decision_id", UUID.class);
        Decision decision = decisionId == null ? null : new Decision(decisionId,
                rs.getObject("actor_id", UUID.class), rs.getString("decision"), rs.getString("comment"),
                rs.getObject("decided_at", OffsetDateTime.class));
        return new Task(rs.getObject("id", UUID.class), rs.getObject("request_id", UUID.class),
                rs.getInt("revision_no"), rs.getInt("sequence_no"), rs.getString("name"), rs.getString("role"),
                rs.getObject("assignee_id", UUID.class), rs.getString("status"),
                rs.getObject("activated_at", OffsetDateTime.class), rs.getObject("due_at", OffsetDateTime.class),
                rs.getObject("completed_at", OffsetDateTime.class), decision,rs.getString("assignment_scope"),rs.getObject("required_department_id",UUID.class),
                rs.getString("department_name"),rs.getString("purpose"),rs.getBigDecimal("amount"),rs.getObject("submitted_at",OffsetDateTime.class));
    }
}
