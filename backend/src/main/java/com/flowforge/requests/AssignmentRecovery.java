package com.flowforge.requests;

import java.util.List;
import java.util.UUID;
import com.flowforge.audit.PurchaseEvents;
import com.flowforge.auth.CurrentActor;
import com.flowforge.common.web.ApiFailure;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/assignments")
@PreAuthorize("hasRole('IDENTITY_ADMIN')")
public class AssignmentRecovery {
    private final JdbcTemplate db;
    private final ApprovalTaskRepository tasks;
    private final PurchaseEvents events;
    static final String BLOCKED="""
            FROM flowforge.approval_task t
            JOIN flowforge.approval_request q ON q.id=t.request_id AND q.current_revision_no=t.revision_no
            JOIN flowforge.workflow_stage s ON s.id=t.workflow_stage_id
            LEFT JOIN flowforge.department d ON d.id=t.required_department_id
            WHERE t.status IN ('OPEN','WAITING') AND q.status='PENDING_APPROVAL'
            AND (NOT EXISTS (SELECT 1 FROM flowforge.department_authorized_task a WHERE a.id=t.id)
                 OR NOT EXISTS (SELECT 1 FROM flowforge.user_role ur
                     WHERE ur.user_id=t.assignee_id AND ur.role_id=s.assignment_role_id)
                 OR NOT EXISTS (SELECT 1 FROM flowforge.user_role ur JOIN flowforge.app_role r ON r.id=ur.role_id
                     WHERE ur.user_id=t.assignee_id AND r.code='APPROVER'))
            """;

    AssignmentRecovery(JdbcTemplate db,ApprovalTaskRepository tasks,PurchaseEvents events) {
        this.db=db;
        this.tasks=tasks;
        this.events=events;
    }

    public record Blocked(UUID taskId,String reference,String stage,String departmentCode,String status) {}

    @GetMapping
    public List<Blocked> list(@RequestParam(defaultValue="0") @Min(0) int page) {
        return db.query("SELECT t.id,q.public_reference,s.name,d.department_code,t.status "+BLOCKED+
                " ORDER BY t.created_at,t.id LIMIT 10 OFFSET ?",(rs,n)->new Blocked(rs.getObject(1,UUID.class),
                rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5)),page*10L);
    }

    @PostMapping("/{task}/recover")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void recover(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID task) {
        var rows=db.queryForList("""
                SELECT q.id,q.requester_id,t.assignee_id,t.revision_no,t.status,t.required_department_id,
                       s.assignment_user_id,s.assignment_role_id
                """+BLOCKED+" AND t.id=? FOR UPDATE OF q,t",task);
        if(rows.isEmpty()) throw conflict();
        var row=rows.getFirst();
        UUID next=tasks.eligibleAssignee((UUID)row.get("requester_id"),(UUID)row.get("assignment_role_id"),
                (UUID)row.get("assignment_user_id"),(UUID)row.get("required_department_id"));
        if(next.equals(row.get("assignee_id"))) throw conflict();
        db.update("UPDATE flowforge.approval_task SET assignee_id=?,version=version+1 WHERE id=?",next,task);
        events.append("APPROVAL_REASSIGNED",CurrentActor.from(jwt).userId(),(UUID)row.get("id"),
                (int)row.get("revision_no"),task,"OPEN".equals(row.get("status")),next);
        db.update("""
                INSERT INTO flowforge.audit_event(actor_id,entity_type,entity_id,action,correlation_id,payload_json)
                VALUES(?,'TASK',?,'ASSIGNEE_CHANGED',?,jsonb_build_object('previous',CAST(? AS uuid),'next',CAST(? AS uuid)))
                """,CurrentActor.from(jwt).userId(),task,UUID.randomUUID().toString(),row.get("assignee_id"),next);
    }
    private static ApiFailure conflict() {
        return new ApiFailure(HttpStatus.CONFLICT,"RECOVERY_UNAVAILABLE","Refresh the blocked assignment list.");
    }
}
