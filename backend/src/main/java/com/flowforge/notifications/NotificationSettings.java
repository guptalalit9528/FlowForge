package com.flowforge.notifications;

import java.time.Duration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("flowforge.notifications")
public record NotificationSettings(
        @DefaultValue("50") @Min(1) @Max(250) int batchSize,
        @DefaultValue("5") @Min(1) @Max(20) int maximumAttempts,
        @DefaultValue("1m") Duration lease,
        @DefaultValue("2s") Duration initialDelay,
        @DefaultValue("10m") Duration maximumDelay,
        @DefaultValue("12h") Duration reminderBeforeDue,
        @DefaultValue("24h") Duration escalateAfterDue,
        String escalationEmail) {

    public NotificationSettings {
        if (lease.isNegative() || lease.isZero() || initialDelay.toMillis() < 1
                || maximumDelay.compareTo(initialDelay) < 0 || maximumDelay.compareTo(Duration.ofDays(1)) > 0
                || reminderBeforeDue.isNegative() || escalateAfterDue.isNegative()) {
            throw new IllegalArgumentException("Invalid notification lease, retry, or SLA policy.");
        }
    }
}
