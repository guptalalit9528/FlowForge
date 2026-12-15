package com.flowforge.notifications;

import java.util.concurrent.ThreadLocalRandom;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OutboxProcessor {
    private final OutboxRepository outbox;
    private final NotificationDelivery delivery;
    private final NotificationSettings settings;
    private final TransactionTemplate tx;
    private final MeterRegistry meters;

    OutboxProcessor(OutboxRepository outbox, NotificationDelivery delivery, NotificationSettings settings,
                    PlatformTransactionManager transactionManager, MeterRegistry meters) {
        this.outbox = outbox;
        this.delivery = delivery;
        this.settings = settings;
        this.tx = new TransactionTemplate(transactionManager);
        this.meters = meters;
    }

    public int drain() {
        var claims = tx.execute(status -> {
            outbox.expireExhausted(settings.maximumAttempts(), settings.batchSize());
            return outbox.claim(settings.batchSize(), settings.maximumAttempts(), settings.lease());
        });
        for (var claim : claims) {
            meters.timer("flowforge.notifications.processing").record(() -> process(claim));
        }
        return claims.size();
    }

    private void process(OutboxRepository.Claim claim) {
        try {
            tx.executeWithoutResult(status -> {
                if (outbox.lock(claim)) {
                    delivery.deliver(claim);
                    outbox.sent(claim);
                }
            });
        } catch (RuntimeException failure) {
            boolean permanent = failure instanceof NotificationDelivery.PermanentFailure;
            boolean terminal = permanent || claim.attempts() >= settings.maximumAttempts();
            String code = permanent ? "INVALID_EVENT" : "DELIVERY_FAILED";
            meters.counter("flowforge.outbox.failures").increment();
            if (!terminal) {
                meters.counter("flowforge.outbox.retries").increment();
            }
            tx.executeWithoutResult(status -> outbox.fail(claim, terminal, terminal ? 0 : retryDelay(claim.attempts()), code));
        }
    }

    long retryDelay(int attempts) {
        long upper = Math.min(settings.maximumDelay().toMillis(),
                settings.initialDelay().toMillis() * (1L << Math.min(attempts - 1, 19)));
        return ThreadLocalRandom.current().nextLong(Math.max(1, upper / 2), upper + 1);
    }
}
