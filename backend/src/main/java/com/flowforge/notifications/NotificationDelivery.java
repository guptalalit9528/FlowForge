package com.flowforge.notifications;

import java.util.UUID;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.common.web.BusinessJson;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class NotificationDelivery {
    static class PermanentFailure extends RuntimeException {}

    private final JdbcTemplate jdbc;
    private final BusinessJson json;
    private final SecurityAudit audit;

    NotificationDelivery(JdbcTemplate jdbc, BusinessJson json, SecurityAudit audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.audit = audit;
    }

    void deliver(OutboxRepository.Claim claim) {
        var payload = json.read(claim.payload());
        UUID request = identifier(payload.path("requestId").asString(), true);
        UUID task = identifier(payload.path("taskId").asString(), false);
        switch (claim.type()) {
            case "REQUEST_SUBMITTED" -> owner(claim, request, task, "Purchase submitted");
            case "REQUEST_RESUBMITTED" -> owner(claim, request, task, "Purchase resubmitted");
            case "REQUEST_APPROVED" -> owner(claim, request, task, "Purchase approved");
            case "REQUEST_REJECTED" -> owner(claim, request, task, "Purchase rejected");
            case "REQUEST_RETURNED_FOR_CORRECTION" -> owner(claim, request, task, "Purchase returned for correction");
            case "APPROVAL_REASSIGNED" -> create(claim,request,task,assignee(request,task,true),
                    claim.type(),"Approval reassigned");
            case "APPROVAL_TASK_ACTIVATED" -> {
                UUID recipient = assignee(request, task, false);
                create(claim, request, task, recipient, "APPROVAL_TASK_ASSIGNED", "Approval assigned");
                create(claim, request, task, recipient, claim.type(), "Approval ready");
            }
            case "APPROVAL_REMINDER_CREATED" -> create(claim, request, task, assignee(request, task, true),
                    claim.type(), "Approval reminder");
            case "APPROVAL_SLA_BREACHED" -> create(claim, request, task, assignee(request, task, true),
                    claim.type(), "Approval overdue");
            case "APPROVAL_ESCALATED" -> {
                UUID recipient = identifier(payload.path("recipientId").asString(), true);
                if (assignee(request, task, true) != null && escalationEligible(recipient)) {
                    create(claim, request, task, recipient, claim.type(), "Approval SLA escalation");
                }
            }
            case "TASK_APPROVED", "TASK_REJECTED" -> { /* The request and activation events carry the notices. */ }
            default -> throw new PermanentFailure();
        }
    }

    private void owner(OutboxRepository.Claim claim, UUID request, UUID task, String title) {
        var recipients = jdbc.query("SELECT requester_id FROM flowforge.approval_request WHERE id = ?",
                (rs, row) -> rs.getObject(1, UUID.class), request);
        if (recipients.isEmpty()) {
            throw new PermanentFailure();
        }
        create(claim, request, task, recipients.getFirst(), claim.type(), title);
    }

    private UUID assignee(UUID request, UUID task, boolean active) {
        if (task == null) {
            throw new PermanentFailure();
        }
        if (active && jdbc.query("""
                SELECT id FROM flowforge.approval_request WHERE id = ? FOR SHARE
                """, (rs, row) -> rs.getObject(1, UUID.class), request).isEmpty()) {
            return null;
        }
        var rows = jdbc.query("""
                SELECT t.assignee_id FROM flowforge.approval_task t
                JOIN flowforge.approval_request q ON q.id = t.request_id
                WHERE t.id = ? AND q.id = ? AND (NOT ? OR (
                   t.status = 'OPEN' AND q.status = 'PENDING_APPROVAL' AND t.revision_no = q.current_revision_no))
                """, (rs, row) -> rs.getObject(1, UUID.class), task, request, active);
        return rows.stream().findFirst().orElse(null);
    }

    private boolean escalationEligible(UUID user) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM flowforge.app_user u
                    JOIN flowforge.user_role ur ON ur.user_id = u.id
                    JOIN flowforge.app_role r ON r.id = ur.role_id
                    WHERE u.id = ? AND u.enabled AND r.code IN ('APPROVER', 'SENIOR_MANAGEMENT')
                    GROUP BY u.id HAVING count(*) = 2)
                """, Boolean.class, user));
    }

    private void create(OutboxRepository.Claim claim, UUID request, UUID task, UUID recipient,
                        String purpose, String title) {
        if (recipient == null) {
            return;
        }
        UUID id = UUID.randomUUID();
        int created = jdbc.update("""
                INSERT INTO flowforge.notification
                    (id, recipient_id, source_event_id, request_id, task_id, purpose, title, message)
                SELECT ?, u.id, ?, ?, ?, ?, ?, 'Open FlowForge to see available details.'
                FROM flowforge.app_user u WHERE u.id = ? AND u.enabled
                ON CONFLICT (source_event_id, recipient_id, purpose) DO NOTHING
                """, id, claim.id(), request, task, purpose, title, recipient);
        if (created == 1) {
            audit.record("NOTIFICATION_CREATED", null, "NOTIFICATION", id);
        }
    }

    private static UUID identifier(String value, boolean required) {
        if (!required && (value == null || value.isEmpty())) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new PermanentFailure();
        }
    }
}
