package com.flowforge.audit;

import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class SecurityAudit {

    private static final UUID UNATTRIBUTED = new UUID(0, 0);
    private final JdbcTemplate jdbc;

    public SecurityAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(String action, UUID actor, String entityType, UUID entity) {
        record(action, actor, entityType, entity, null);
    }

    public void record(String action, UUID actor, String entityType, UUID entity, String role) {
        String correlationId = MDC.get("correlationId");
        jdbc.update("""
                INSERT INTO flowforge.audit_event (actor_id, entity_type, entity_id, action, correlation_id, payload_json)
                VALUES (?, ?, ?, ?, ?, jsonb_strip_nulls(jsonb_build_object('role', CAST(? AS text))))
                """, actor, entityType, entity == null ? UNATTRIBUTED : entity, action,
                correlationId == null ? UUID.randomUUID().toString() : correlationId, role);
    }
}
