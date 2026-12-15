package com.flowforge.notifications;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.flowforge.audit.SecurityAudit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxRepository {
    public record Claim(UUID id, UUID token, String type, String payload, int attempts) {}
    public record Status(UUID id, String type, String state, int attempts, OffsetDateTime lastAttemptAt,
                         OffsetDateTime nextRetryAt, String errorCode) {}

    private final JdbcTemplate jdbc;
    private final SecurityAudit audit;

    OutboxRepository(JdbcTemplate jdbc, SecurityAudit audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    List<Claim> claim(int size, int maximum, Duration lease) {
        return jdbc.query("""
                WITH selected AS (
                    SELECT id FROM flowforge.outbox_message
                    WHERE attempts < ? AND ((state = 'PENDING' AND available_at <= clock_timestamp())
                         OR (state = 'CLAIMED' AND lease_until <= clock_timestamp()))
                    ORDER BY CASE WHEN state = 'CLAIMED' THEN lease_until ELSE available_at END, id
                    LIMIT ? FOR UPDATE SKIP LOCKED
                )
                UPDATE flowforge.outbox_message o SET state = 'CLAIMED', claim_token = gen_random_uuid(),
                    last_attempt_at = clock_timestamp(), attempts = attempts + 1,
                    lease_until = clock_timestamp() + (? * interval '1 millisecond')
                FROM selected WHERE o.id = selected.id
                RETURNING o.id, o.claim_token, o.message_type, o.payload_json::text, o.attempts
                """, (rs, row) -> new Claim(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                rs.getString(4), rs.getInt(5)), maximum, size, lease.toMillis());
    }

    boolean lock(Claim claim) {
        return !jdbc.query("""
                SELECT id FROM flowforge.outbox_message WHERE id = ? AND state = 'CLAIMED'
                  AND claim_token = ? AND lease_until > clock_timestamp() FOR UPDATE
                """, (rs, row) -> rs.getObject(1, UUID.class), claim.id(), claim.token()).isEmpty();
    }

    void sent(Claim claim) {
        jdbc.update("""
                UPDATE flowforge.outbox_message SET state = 'SENT', claim_token = NULL, lease_until = NULL,
                    delivered_at = clock_timestamp(), last_error = NULL WHERE id = ? AND claim_token = ?
                """, claim.id(), claim.token());
    }

    void fail(Claim claim, boolean terminal, long delayMillis, String reason) {
        int changed = jdbc.update("""
                UPDATE flowforge.outbox_message SET state = ?, available_at = clock_timestamp() + (? * interval '1 millisecond'),
                    claim_token = NULL, lease_until = NULL, last_error = ?
                WHERE id = ? AND state = 'CLAIMED' AND claim_token = ?
                """, terminal ? "DEAD" : "PENDING", delayMillis, reason, claim.id(), claim.token());
        if (changed == 1) {
            audit.record("OUTBOX_PROCESSING_FAILED", null, "OUTBOX", claim.id());
            if (terminal) {
                audit.record("OUTBOX_PROCESSING_EXHAUSTED", null, "OUTBOX", claim.id());
            }
        }
    }

    void expireExhausted(int maximum, int size) {
        var expired = jdbc.query("""
                WITH expired AS (
                    SELECT id FROM flowforge.outbox_message WHERE attempts >= ?
                    AND ((state = 'CLAIMED' AND lease_until <= clock_timestamp()) OR state = 'PENDING')
                    ORDER BY available_at, id LIMIT ? FOR UPDATE SKIP LOCKED
                )
                UPDATE flowforge.outbox_message o SET state = 'DEAD', last_error = 'ATTEMPTS_EXHAUSTED',
                    claim_token = NULL, lease_until = NULL FROM expired WHERE o.id = expired.id RETURNING o.id
                """, (rs, row) -> rs.getObject(1, UUID.class), maximum, size);
        expired.forEach(id -> audit.record("OUTBOX_PROCESSING_EXHAUSTED", null, "OUTBOX", id));
    }

    Optional<Status> status(UUID id) {
        return jdbc.query("""
                SELECT id, message_type, state, attempts, last_attempt_at,
                       CASE WHEN state = 'PENDING' THEN available_at END, last_error
                FROM flowforge.outbox_message WHERE id = ?
                """, (rs, row) -> new Status(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getInt(4), rs.getObject(5, OffsetDateTime.class), rs.getObject(6, OffsetDateTime.class),
                rs.getString(7)), id).stream().findFirst();
    }

    boolean retry(UUID id) {
        return jdbc.update("""
                UPDATE flowforge.outbox_message SET state = 'PENDING', attempts = 0, available_at = clock_timestamp(),
                    last_error = NULL WHERE id = ? AND state = 'DEAD'
                """, id) == 1;
    }
}
