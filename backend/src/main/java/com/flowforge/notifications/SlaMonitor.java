package com.flowforge.notifications;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.flowforge.audit.PurchaseEvents;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SlaMonitor {
    private record Task(UUID id, UUID request, int revision, UUID owner, UUID assignee, OffsetDateTime due) {}

    private final JdbcTemplate jdbc;
    private final PurchaseEvents events;
    private final NotificationSettings settings;
    private final Clock clock;
    private final TransactionTemplate tx;

    SlaMonitor(JdbcTemplate jdbc, PurchaseEvents events, NotificationSettings settings, Clock clock,
               PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.events = events;
        this.settings = settings;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public void scan() {
        scanAt(OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
    }

    void scanAt(OffsetDateTime now) {
        OffsetDateTime near = now.plus(settings.reminderBeforeDue());
        OffsetDateTime escalationCutoff = now.minus(settings.escalateAfterDue());
        tx.executeWithoutResult(transaction -> {
            var tasks = jdbc.query("""
                    SELECT t.id, q.id, t.revision_no, q.requester_id, t.assignee_id, t.due_at
                    FROM flowforge.approval_task t JOIN flowforge.approval_request q ON q.id = t.request_id
                    WHERE t.status = 'OPEN' AND t.activated_at IS NOT NULL AND q.status = 'PENDING_APPROVAL'
                      AND t.revision_no = q.current_revision_no AND t.due_at <= ?
                      AND (
                        (t.due_at > ? AND NOT EXISTS (SELECT 1 FROM flowforge.approval_sla_occurrence e
                             WHERE e.task_id = t.id AND e.kind = 'REMINDER'))
                        OR (t.due_at <= ? AND NOT EXISTS (SELECT 1 FROM flowforge.approval_sla_occurrence e
                             WHERE e.task_id = t.id AND e.kind = 'BREACH'))
                        OR (t.due_at <= ? AND NOT EXISTS (SELECT 1 FROM flowforge.approval_sla_occurrence e
                             WHERE e.task_id = t.id AND e.kind = 'ESCALATION'))
                      )
                    ORDER BY t.due_at, q.id LIMIT ? FOR UPDATE OF q SKIP LOCKED
                    """, (rs, row) -> new Task(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                    rs.getInt(3), rs.getObject(4, UUID.class), rs.getObject(5, UUID.class),
                    rs.getObject(6, OffsetDateTime.class)), near, now, now, escalationCutoff, settings.batchSize());
            for (Task task : tasks) {
                if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM flowforge.approval_task t
                            JOIN flowforge.approval_request q ON q.id = t.request_id
                            WHERE t.id = ? AND t.status = 'OPEN' AND q.status = 'PENDING_APPROVAL'
                              AND q.current_revision_no = t.revision_no)
                        """, Boolean.class, task.id()))) {
                    continue;
                }
                if (task.due().isAfter(now)) {
                    record(task, now, "REMINDER", "APPROVAL_REMINDER_CREATED", task.assignee());
                } else {
                    record(task, now, "BREACH", "APPROVAL_SLA_BREACHED", task.assignee());
                    if (!task.due().isAfter(escalationCutoff)) {
                        UUID recipient = escalationRecipient(task);
                        record(task, now, "ESCALATION", recipient == null
                                ? "APPROVAL_ESCALATION_UNAVAILABLE" : "APPROVAL_ESCALATED", recipient);
                    }
                }
            }
        });
    }

    private UUID escalationRecipient(Task task) {
        if (settings.escalationEmail() == null || settings.escalationEmail().isBlank()) {
            return null;
        }
        return jdbc.query("""
                SELECT u.id FROM flowforge.app_user u JOIN flowforge.user_role ur ON ur.user_id = u.id
                JOIN flowforge.app_role r ON r.id = ur.role_id
                WHERE u.email = lower(btrim(?)) AND u.id <> ? AND u.id <> ? AND u.enabled
                  AND r.code IN ('APPROVER', 'SENIOR_MANAGEMENT')
                GROUP BY u.id HAVING count(*) = 2
                """, (rs, row) -> rs.getObject(1, UUID.class), settings.escalationEmail(), task.owner(),
                task.assignee()).stream().findFirst().orElse(null);
    }

    private void record(Task task, OffsetDateTime now, String kind, String action, UUID recipient) {
        if (jdbc.update("""
                INSERT INTO flowforge.approval_sla_occurrence (task_id, kind, occurred_at, recipient_id)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, task.id(), kind, now, recipient) == 1) {
            events.append(action, null, task.request(), task.revision(), task.id(), recipient != null, recipient);
        }
    }
}
