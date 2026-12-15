package com.flowforge.auth;

import java.time.Clock;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LoginRateLimiterTest {

    @Test
    void boundsAttemptsPerSourceAndResetsAfterWindow() {
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenReturn(0L);
        var limiter = new LoginRateLimiter(clock);
        for (int i = 0; i < 12; i++) {
            assertThat(limiter.allow("127.0.0.1")).isTrue();
        }
        assertThat(limiter.allow("127.0.0.1")).isFalse();
        assertThat(limiter.allow("127.0.0.2")).isTrue();
        when(clock.millis()).thenReturn(60_000L);
        assertThat(limiter.allow("127.0.0.1")).isTrue();
    }

    @Test
    void boundsAggregateAttemptsAcrossManySources() {
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenReturn(0L);
        var limiter = new LoginRateLimiter(clock);
        int allowed = 0;
        for (int i = 0; i < 200; i++) {
            if (limiter.allow("source-" + i)) {
                allowed++;
            }
        }
        assertThat(allowed).isEqualTo(120);
    }
}
