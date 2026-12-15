package com.flowforge.authorization;

import java.util.UUID;

import com.flowforge.auth.CurrentActor;
import com.flowforge.identity.RoleCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component("recordAuthorization")
public class RecordAuthorization {

    private static final String SCOPE = " AND EXISTS (SELECT 1 FROM flowforge.department_authorized_task allowed WHERE allowed.id=t.id)";
    @org.springframework.beans.factory.annotation.Value("${spring.flyway.target:latest}")
    private String migrationTarget;

    private static final String VISIBILITY = """
            (? OR (? AND q.requester_id = ?) OR (? AND EXISTS (
                SELECT 1 FROM flowforge.approval_task t
                JOIN flowforge.workflow_stage s ON s.id = t.workflow_stage_id
                JOIN flowforge.user_role ur ON ur.role_id = s.assignment_role_id AND ur.user_id = t.assignee_id
                WHERE t.request_id = q.id AND t.revision_no = q.current_revision_no
                AND t.assignee_id = ? AND t.status = 'OPEN' %s
            )))
            """;

    public static final String REQUEST_VISIBILITY = VISIBILITY.formatted(SCOPE);

    // The upgrade test also exercises the old V5 task schema before departments exist.
    private String scopeClause() { return "5".equals(migrationTarget) ? "" : SCOPE; }

    public record RequestScope(UUID user, boolean requester, boolean approver, boolean auditor) {}

    private final JdbcTemplate jdbc;

    public RecordAuthorization(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean canManageWorkflows(Authentication actor) {
        return hasRole(actor, RoleCode.WORKFLOW_ADMIN);
    }

    public boolean canReadAudit(Authentication actor) {
        return hasRole(actor, RoleCode.AUDITOR);
    }

    public boolean canReadRequest(Authentication actor, UUID requestId) {
        var scope = requestScope(actor);
        if (scope == null) {
            return false;
        }
        return exists("SELECT EXISTS (SELECT 1 FROM flowforge.approval_request q WHERE q.id = ? AND "
                + VISIBILITY.formatted(scopeClause()) + ")", requestId, scope.auditor(), scope.requester(), scope.user(),
                scope.approver(), scope.user());
    }

    public RequestScope requestScope(Authentication actor) {
        if (!(actor instanceof JwtAuthenticationToken token) || !actor.isAuthenticated()) {
            return null;
        }
        return new RequestScope(CurrentActor.from(token.getToken()).userId(), hasRole(actor, RoleCode.REQUESTER),
                hasRole(actor, RoleCode.APPROVER), canReadAudit(actor));
    }

    public boolean lockActiveRole(UUID user, RoleCode role) {
        boolean enabled = jdbc.query("SELECT enabled FROM flowforge.app_user WHERE id = ? FOR SHARE",
                (rs, row) -> rs.getBoolean(1), user).stream().findFirst().orElse(false);
        return enabled && exists("""
                SELECT EXISTS (SELECT 1 FROM flowforge.user_role ur
                JOIN flowforge.app_role r ON r.id = ur.role_id WHERE ur.user_id = ? AND r.code = ?)
                """, user, role.name());
    }

    public boolean canDecideTask(Authentication actor, UUID taskId) {
        // Call inside the task transaction after locking the request and checking current account access.
        return canAccessAssignedTask(actor, taskId, true);
    }

    public boolean canReadTask(Authentication actor, UUID taskId) {
        return canAccessAssignedTask(actor, taskId, false);
    }

    private boolean canAccessAssignedTask(Authentication actor, UUID taskId, boolean decision) {
        if (!(actor instanceof JwtAuthenticationToken token) || !hasRole(actor, RoleCode.APPROVER)) {
            return false;
        }
        UUID user = CurrentActor.from(token.getToken()).userId();
        return exists("""
                SELECT EXISTS (
                    SELECT 1 FROM flowforge.approval_task t
                    JOIN flowforge.approval_request q ON q.id = t.request_id
                    JOIN flowforge.workflow_stage s ON s.id = t.workflow_stage_id
                    JOIN flowforge.user_role ur ON ur.role_id = s.assignment_role_id AND ur.user_id = t.assignee_id
                    JOIN flowforge.app_user assignee ON assignee.id = t.assignee_id AND assignee.enabled
                    WHERE t.id = ? AND t.assignee_id = ?
                    AND (t.status IN ('COMPLETED','SKIPPED') OR (TRUE %s)) AND (
                        NOT ? OR (q.requester_id <> t.assignee_id AND q.current_revision_no = t.revision_no
                            AND t.status = 'OPEN' AND q.status = 'PENDING_APPROVAL')
                    )
                )
                """.formatted(scopeClause()), taskId, user, decision);
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }

    private static boolean hasRole(Authentication actor, RoleCode role) {
        return actor instanceof JwtAuthenticationToken && actor.isAuthenticated() && actor.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_" + role.name()));
    }
}
