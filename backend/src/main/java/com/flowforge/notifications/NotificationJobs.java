package com.flowforge.notifications;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(NotificationSettings.class)
class NotificationConfiguration {}

@Component
@ConditionalOnProperty(prefix = "flowforge.notifications", name = "enabled", matchIfMissing = true)
class NotificationJobs {
    private final OutboxProcessor processor;
    private final SlaMonitor monitor;

    NotificationJobs(OutboxProcessor processor, SlaMonitor monitor, JdbcTemplate jdbc, MeterRegistry registry) {
        this.processor = processor;
        this.monitor = monitor;
        Gauge.builder("flowforge.outbox.pending", jdbc, db -> db.queryForObject(
                "SELECT count(*) FROM flowforge.outbox_message WHERE state = 'PENDING'", Long.class)).register(registry);
        Gauge.builder("flowforge.approvals.active", jdbc, db -> db.queryForObject(
                "SELECT count(*) FROM flowforge.approval_task WHERE status = 'OPEN'", Long.class)).register(registry);
        Gauge.builder("flowforge.approvals.overdue", jdbc, db -> db.queryForObject("""
                SELECT count(*) FROM flowforge.approval_task WHERE status = 'OPEN' AND due_at < clock_timestamp()
                """, Long.class)).register(registry);
    }

    @Scheduled(fixedDelayString = "${flowforge.notifications.poll-interval:2s}")
    void deliver() {
        processor.drain();
    }

    @Scheduled(fixedDelayString = "${flowforge.notifications.sla-interval:30s}")
    void scan() {
        monitor.scan();
    }
}
