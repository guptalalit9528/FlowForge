package com.flowforge;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

final class ReportingFixture {
    private static final OffsetDateTime START = OffsetDateTime.parse("2026-01-10T00:00:00Z");
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final UUID version;
    private final UUID stage;
    private final UUID owner;
    private final UUID manager;

    ReportingFixture(JdbcTemplate jdbc, PlatformTransactionManager transactions, UUID version) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        this.version = version;
        stage = jdbc.queryForObject("SELECT id FROM flowforge.workflow_stage WHERE workflow_version_id = ?", UUID.class,
                version);
        owner = jdbc.queryForObject("SELECT id FROM flowforge.app_user WHERE email = 'requester@example.invalid'", UUID.class);
        manager = jdbc.queryForObject("SELECT id FROM flowforge.app_user WHERE email = 'manager@example.invalid'", UUID.class);
    }

    void insert() {
        tx.executeWithoutResult(transaction -> {
            var approved = request("APPROVED", 1, 2);
            task(approved, 1, START, 2, "APPROVE");
            var rejected = request("REJECTED", 1, 6);
            task(rejected, 1, START, 6, "REJECT");
            var corrected = request("APPROVED", 2, 10);
            task(corrected, 1, START, 2, "RETURN_FOR_CORRECTION");
            revision(corrected, 2, START.plusHours(5));
            task(corrected, 2, START.plusHours(5), 5, "APPROVE");
            task(request("PENDING_APPROVAL", 1, null), 1, START, 0, null);
            task(request("RETURNED_FOR_CORRECTION", 1, null), 1, START, 3, "RETURN_FOR_CORRECTION");
            jdbc.update("""
                    INSERT INTO flowforge.approval_request
                        (public_reference, requester_id, request_type, status, draft_workflow_code,
                         draft_payload, created_at, updated_at)
                    VALUES ('REPORT-DRAFT', ?, 'PURCHASE', 'DRAFT', 'REPORT_FIXTURE', '{}', ?, ?)
                    """, owner, START, START);
        });
    }

    private UUID request(String status, int revision, Integer finished) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO flowforge.approval_request
                    (id, public_reference, requester_id, workflow_version_id, request_type, status,
                     current_revision_no, created_at, updated_at, completed_at)
                VALUES (?, ?, ?, ?, 'PURCHASE', ?, ?, ?, ?, ?)
                """, id, id.toString(), owner, version, status, revision, START, START,
                finished == null ? null : START.plusHours(finished));
        revision(id, 1, START);
        return id;
    }

    private void revision(UUID id, int revision, OffsetDateTime time) {
        jdbc.update("""
                INSERT INTO flowforge.approval_request_revision
                    (request_id, revision_no, workflow_version_id, submitted_by, submitted_at,
                     amount, currency, payload_json, route_snapshot_json)
                VALUES (?, ?, ?, ?, ?, 8000, 'INR', '{}', '[1]')
                """, id, revision, version, owner, time);
    }

    private void task(UUID request, int revision, OffsetDateTime active, int hours, String action) {
        UUID id = UUID.randomUUID();
        OffsetDateTime decided = action == null ? null : active.plusHours(hours);
        jdbc.update("""
                INSERT INTO flowforge.approval_task
                    (id, request_id, revision_no, workflow_version_id, workflow_stage_id, assignee_id,
                     status, due_at, created_at, activated_at, completed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, request, revision, version, stage, manager, action == null ? "OPEN" : "COMPLETED",
                active.plusHours(4), active, active, decided);
        if (decided != null) {
            jdbc.update("""
                    INSERT INTO flowforge.approval_decision (task_id, actor_id, decision, comment, decided_at)
                    VALUES (?, ?, ?, 'Synthetic reporting test', ?)
                    """, id, manager, action, decided);
        }
    }
}
