package dev.distributedorders.order;

import dev.distributedorders.observability.TraceHeaders;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
class OutboxRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    OutboxRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    void enqueue(OrderSubmittedEvent event) {
        enqueue(event.eventId(), event.orderId(), event.eventType(), OrderSubmittedEvent.TOPIC, event);
    }

    void enqueue(UUID eventId, UUID orderId, String type, String topic, Object event) {
        jdbc.update("""
                INSERT INTO event_outbox (event_id, order_id, event_type, topic, payload, traceparent)
                VALUES (?, ?, ?, ?, ?, ?)
                """, eventId, orderId, type, topic,
                mapper.writeValueAsString(event), TraceHeaders.current());
    }

    Optional<Claim> claim() {
        var token = UUID.randomUUID();
        var rows = jdbc.query("""
                WITH candidate AS (
                    SELECT event_id FROM event_outbox
                    WHERE published_at IS NULL AND failed_at IS NULL AND available_at <= now()
                      AND (lease_until IS NULL OR lease_until <= now())
                    ORDER BY created_at, event_id
                    FOR UPDATE SKIP LOCKED LIMIT 1
                )
                UPDATE event_outbox o SET lease_token = ?, lease_until = now() + interval '60 seconds'
                FROM candidate c WHERE o.event_id = c.event_id
                RETURNING o.event_id, o.order_id, o.topic, o.payload, o.failure_count, o.traceparent
                """, (rs, row) -> new Claim(rs.getObject("event_id", UUID.class),
                rs.getObject("order_id", UUID.class), rs.getString("topic"), rs.getString("payload"),
                rs.getInt("failure_count"), token, rs.getString("traceparent")), token);
        return rows.stream().findFirst();
    }

    void published(Claim claim) {
        jdbc.update("""
                UPDATE event_outbox SET published_at = now(), lease_token = NULL, lease_until = NULL, last_error = NULL
                WHERE event_id = ? AND lease_token = ? AND published_at IS NULL
                """, claim.eventId(), claim.token());
    }

    void failed(Claim claim, String error) {
        int failures = claim.failureCount() + 1;
        int delaySeconds = Math.min(30, 1 << Math.min(failures - 1, 5));
        jdbc.update("""
                UPDATE event_outbox SET failure_count = ?, last_error = ?,
                    available_at = now() + (? * interval '1 second'),
                    failed_at = CASE WHEN ? >= 5 THEN now() ELSE NULL END,
                    lease_token = NULL, lease_until = NULL
                WHERE event_id = ? AND lease_token = ? AND published_at IS NULL
                """, failures, error.substring(0, Math.min(error.length(), 160)), delaySeconds,
                failures, claim.eventId(), claim.token());
    }

    record Claim(UUID eventId, UUID orderId, String topic, String payload, int failureCount, UUID token, String traceparent) {}
}
