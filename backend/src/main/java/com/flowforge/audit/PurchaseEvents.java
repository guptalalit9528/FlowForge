package com.flowforge.audit;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import com.flowforge.common.web.BusinessJson;
import com.flowforge.requests.PurchaseViews.Event;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class PurchaseEvents {
    private final JdbcTemplate jdbc;
    private final BusinessJson json;

    public PurchaseEvents(JdbcTemplate jdbc, BusinessJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void append(String action, UUID actor, UUID request, int revision, UUID task, boolean notify) {
        append(action, actor, request, revision, task, notify, null);
    }

    public void append(String action, UUID actor, UUID request, int revision, UUID task, boolean notify, UUID recipient) {
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("requestId", request);
        metadata.put("revision", revision);
        if (task != null) {
            metadata.put("taskId", task);
        }
        if (recipient != null && "APPROVAL_ESCALATED".equals(action)) {
            metadata.put("recipientId", recipient);
        }
        String payload = json.write(metadata);
        String correlation = MDC.get("correlationId");
        jdbc.update("""
                INSERT INTO flowforge.audit_event
                    (occurred_at, actor_id, entity_type, entity_id, action, correlation_id, payload_json)
                VALUES (clock_timestamp(), ?, 'REQUEST', ?, ?, ?, CAST(? AS jsonb))
                """, actor, request, action, correlation == null ? UUID.randomUUID().toString() : correlation, payload);
        if (notify) {
            String dedupe = action + ":" + request + ":" + revision + (task == null ? "" : ":" + task);
            if ("APPROVAL_REASSIGNED".equals(action)) dedupe += ":"+UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO flowforge.outbox_message (dedupe_key, message_type, payload_json)
                    VALUES (?, ?, CAST(? AS jsonb))
                    """, dedupe, action, payload);
        }
    }

    public List<Event> list(UUID request, int size, long offset) {
        return jdbc.query("""
                SELECT action, actor_id, occurred_at, correlation_id, payload_json::text
                FROM flowforge.audit_event WHERE entity_type = 'REQUEST' AND entity_id = ?
                ORDER BY occurred_at, id LIMIT ? OFFSET ?
                """, (rs, row) -> new Event(rs.getString(1), rs.getObject(2, UUID.class),
                rs.getObject(3, OffsetDateTime.class), rs.getString(4), json.read(rs.getString(5))),
                request, size, offset);
    }
}
