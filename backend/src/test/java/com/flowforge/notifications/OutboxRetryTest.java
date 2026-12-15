package com.flowforge.notifications;

import java.time.Duration;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class OutboxRetryTest {
    @Test
    void exponentialJitterStaysWithinConfiguredBounds() {
        var settings = new NotificationSettings(1, 5, Duration.ofMinutes(1), Duration.ofSeconds(2),
                Duration.ofSeconds(5), Duration.ofHours(12), Duration.ofHours(24), null);
        var worker = new OutboxProcessor(mock(OutboxRepository.class), mock(NotificationDelivery.class),
                settings, mock(PlatformTransactionManager.class), mock(MeterRegistry.class));
        assertThat(worker.retryDelay(1)).isBetween(1000L, 2000L);
        assertThat(worker.retryDelay(2)).isBetween(2000L, 4000L);
        assertThat(worker.retryDelay(5)).isBetween(2500L, 5000L);
    }

    @Test
    void rejectsInvalidSlaAndRetryConfiguration() {
        assertThatThrownBy(() -> new NotificationSettings(1, 5, Duration.ZERO, Duration.ofSeconds(2),
                Duration.ofSeconds(5), Duration.ofHours(12), Duration.ofHours(24), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NotificationSettings(1, 5, Duration.ofMinutes(1), Duration.ofSeconds(2),
                Duration.ofSeconds(1), Duration.ofHours(12), Duration.ofHours(24), null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
