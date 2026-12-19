package dev.distributedorders.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private final OutboxRepository outbox;
    private final EventPublisher publisher;

    OutboxRelay(OutboxRepository outbox, EventPublisher publisher) {
        this.outbox = outbox;
        this.publisher = publisher;
    }

    boolean runOnce() {
        var next = outbox.claim();
        if (next.isEmpty()) {
            return false;
        }
        var claim = next.get();
        try {
            publisher.publish(claim);
        } catch (RuntimeException e) {
            outbox.failed(claim, e.getClass().getSimpleName());
            log.warn("Outbox publication failed for event {}", claim.eventId(), e);
            return true;
        }
        // A crash here can cause the same event to be published again after the lease expires.
        outbox.published(claim);
        return true;
    }
}
