package dev.distributedorders.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
class OutboxScheduler {
    private static final Logger log = LoggerFactory.getLogger(OutboxScheduler.class);
    private final OutboxRelay relay;

    OutboxScheduler(OutboxRelay relay) {
        this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${outbox.relay.delay-ms:1000}")
    void poll() {
        try {
            for (int i = 0; i < 20 && relay.runOnce(); i++) {
                // Bound work per poll so the scheduler can yield.
            }
        } catch (RuntimeException e) {
            log.error("Outbox polling failed", e);
        }
    }
}
