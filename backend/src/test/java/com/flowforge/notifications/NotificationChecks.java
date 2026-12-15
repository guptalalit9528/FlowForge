package com.flowforge.notifications;

import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

public class NotificationChecks {
    private final ConfigurableApplicationContext app;
    private final JdbcTemplate jdbc;
    private final OutboxProcessor processor;
    private final SlaMonitor sla;

    public NotificationChecks(ConfigurableApplicationContext app) {
        this.app = app;
        jdbc = app.getBean(JdbcTemplate.class);
        processor = app.getBean(OutboxProcessor.class);
        sla = app.getBean(SlaMonitor.class);
    }

    public void drain() {
        while (processor.drain() != 0) {
            // Process all currently available batches.
        }
    }

    public UUID verifyProcessing(UUID request) {
        drain();
        UUID source = jdbc.queryForObject("""
                SELECT id FROM flowforge.outbox_message WHERE message_type = 'REQUEST_SUBMITTED'
                    AND payload_json->>'requestId' = ?
                """, UUID.class, request.toString());
        assertThat(notifications(source)).isEqualTo(1);
        // Simulate a recovered abandoned lease for a previously processed event.
        jdbc.update("""
                UPDATE flowforge.outbox_message SET state = 'CLAIMED', delivered_at = NULL,
                    claim_token = gen_random_uuid(), lease_until = now() - interval '1 second'
                WHERE id = ?
                """, source);
        CompletableFuture.allOf(CompletableFuture.runAsync(this::drain), CompletableFuture.runAsync(this::drain)).join();
        assertThat(notifications(source)).isEqualTo(1);
        assertThat(state(source)).isEqualTo("SENT");

        UUID rolledBack = UUID.randomUUID();
        new TransactionTemplate(app.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
            insert(rolledBack, request);
            CompletableFuture.runAsync(this::drain).join();
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.outbox_message WHERE id = ?",
                Integer.class, rolledBack)).isZero();

        var delivery = spy(app.getBean(NotificationDelivery.class));
        var settings = app.getBean(NotificationSettings.class);
        var failing = new OutboxProcessor(app.getBean(OutboxRepository.class), delivery, settings,
                app.getBean(PlatformTransactionManager.class), app.getBean(MeterRegistry.class));
        UUID transientEvent = UUID.randomUUID();
        insert(transientEvent, request);
        doThrow(new TransientDataAccessResourceException("test fixture")).doCallRealMethod().when(delivery).deliver(any());
        failing.drain();
        assertThat(state(transientEvent)).isEqualTo("PENDING");
        assertThat(notifications(transientEvent)).isZero();
        ready(transientEvent);
        failing.drain();
        assertThat(state(transientEvent)).isEqualTo("SENT");
        assertThat(notifications(transientEvent)).isEqualTo(1);

        UUID exhausted = UUID.randomUUID();
        insert(exhausted, request);
        doThrow(new TransientDataAccessResourceException("test fixture")).when(delivery).deliver(any());
        for (int i = 0; i < settings.maximumAttempts(); i++) {
            ready(exhausted);
            failing.drain();
        }
        assertThat(state(exhausted)).isEqualTo("DEAD");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flowforge.audit_event WHERE entity_id = ? AND action = 'OUTBOX_PROCESSING_EXHAUSTED'
                """, Integer.class, exhausted)).isEqualTo(1);
        return exhausted;
    }

    public void verifySla(UUID task) {
        OffsetDateTime due = jdbc.queryForObject("SELECT due_at FROM flowforge.approval_task WHERE id = ?",
                OffsetDateTime.class, task);
        OffsetDateTime activated = jdbc.queryForObject("SELECT activated_at FROM flowforge.approval_task WHERE id = ?",
                OffsetDateTime.class, task);
        assertThat(due).isEqualTo(activated.plusHours(48));
        sla.scanAt(due.minusHours(1));
        sla.scanAt(due.minusMinutes(30));
        assertThat(occurrences(task)).isEqualTo(1);
        sla.scanAt(due.plusSeconds(1));
        sla.scanAt(due.plusMinutes(1));
        assertThat(occurrences(task)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT status FROM flowforge.approval_task WHERE id = ?", String.class, task))
                .isEqualTo("OPEN");
    }

    public void verifyCompleted(UUID task) {
        sla.scanAt(OffsetDateTime.now().plusDays(10));
        assertThat(occurrences(task)).isEqualTo(3);
    }

    public void verifyDecisionRace(UUID task, Runnable decide) {
        OffsetDateTime due = jdbc.queryForObject("SELECT due_at FROM flowforge.approval_task WHERE id = ?",
                OffsetDateTime.class, task);
        CompletableFuture.allOf(CompletableFuture.runAsync(() -> sla.scanAt(due.minusMinutes(1))),
                CompletableFuture.runAsync(decide)).join();
        int before = occurrences(task);
        assertThat(before).isBetween(0, 1);
        sla.scanAt(due.plusHours(72));
        assertThat(occurrences(task)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT status FROM flowforge.approval_task WHERE id = ?", String.class, task))
                .isEqualTo("COMPLETED");
    }

    private int occurrences(UUID task) {
        return jdbc.queryForObject("SELECT count(*) FROM flowforge.approval_sla_occurrence WHERE task_id = ?",
                Integer.class, task);
    }

    private int notifications(UUID source) {
        return jdbc.queryForObject("SELECT count(*) FROM flowforge.notification WHERE source_event_id = ?",
                Integer.class, source);
    }

    private String state(UUID id) {
        return jdbc.queryForObject("SELECT state FROM flowforge.outbox_message WHERE id = ?", String.class, id);
    }

    private void insert(UUID id, UUID request) {
        jdbc.update("""
                INSERT INTO flowforge.outbox_message (id, dedupe_key, message_type, payload_json)
                VALUES (?, ?, 'REQUEST_SUBMITTED', jsonb_build_object('requestId', CAST(? AS uuid)))
                """, id, "it:" + id, request);
    }

    private void ready(UUID id) {
        jdbc.update("UPDATE flowforge.outbox_message SET available_at = now() - interval '1 second' WHERE id = ?", id);
    }
}
