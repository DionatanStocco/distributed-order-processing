package dev.distributedorders.payment;

import dev.distributedorders.observability.TraceHeaders;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "payment.workers.enabled", havingValue = "true", matchIfMissing = true)
class PaymentWorkers {
    private static final Logger log = LoggerFactory.getLogger(PaymentWorkers.class);
    private final PaymentProcessor processor;
    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;

    PaymentWorkers(PaymentProcessor processor, JdbcTemplate jdbc, KafkaTemplate<String, String> kafka) {
        this.processor = processor;
        this.jdbc = jdbc;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelay = 1000)
    void poll() {
        try {
            for (int i = 0; i < 20 && processor.retryOne(); i++) {
                // Bound work per poll.
            }
            for (int i = 0; i < 20 && publishOne(); i++) {
                // Bound work per poll.
            }
        } catch (RuntimeException e) {
            log.error("Payment worker failed", e);
        }
    }

    boolean publishOne() {
        var token = UUID.randomUUID();
        var rows = jdbc.query("""
                WITH candidate AS (
                    SELECT event_id FROM payment_outbox
                    WHERE published_at IS NULL AND failed_at IS NULL AND available_at <= now()
                      AND (lease_until IS NULL OR lease_until <= now())
                    ORDER BY created_at, event_id FOR UPDATE SKIP LOCKED LIMIT 1
                )
                UPDATE payment_outbox o SET lease_token = ?, lease_until = now() + interval '60 seconds'
                FROM candidate c WHERE o.event_id = c.event_id
                RETURNING o.event_id, o.order_id, o.payload, o.failure_count, o.traceparent
                """, (rs, row) -> new Claim(rs.getObject("event_id", UUID.class), rs.getObject("order_id", UUID.class),
                rs.getString("payload"), rs.getInt("failure_count"), rs.getString("traceparent")), token);
        if (rows.isEmpty()) {
            return false;
        }
        var claim = rows.getFirst();
        try {
            kafka.send(TraceHeaders.record(PaymentMessages.OUTCOME_TOPIC, claim.orderId().toString(),
                    claim.payload(), claim.traceparent())).get(12, TimeUnit.SECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            int failures = claim.failures() + 1;
            int delay = Math.min(30, 1 << Math.min(failures - 1, 5));
            jdbc.update("""
                    UPDATE payment_outbox SET failure_count = ?, last_error = ?,
                        available_at = now() + (? * interval '1 second'),
                        failed_at = CASE WHEN ? >= 5 THEN now() ELSE NULL END,
                        lease_token = NULL, lease_until = NULL
                    WHERE event_id = ? AND lease_token = ? AND published_at IS NULL
                    """, failures, e.getClass().getSimpleName(), delay, failures, claim.eventId(), token);
            log.warn("Payment event {} publication failed", claim.eventId(), e);
            return true;
        }
        jdbc.update("""
                UPDATE payment_outbox SET published_at = now(), lease_token = NULL, lease_until = NULL
                WHERE event_id = ? AND lease_token = ? AND published_at IS NULL
                """, claim.eventId(), token);
        return true;
    }

    private record Claim(UUID eventId, UUID orderId, String payload, int failures, String traceparent) {}
}
