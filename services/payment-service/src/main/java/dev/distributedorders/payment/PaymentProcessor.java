package dev.distributedorders.payment;

import dev.distributedorders.observability.TraceHeaders;
import dev.distributedorders.payment.PaymentMessages.Command;
import dev.distributedorders.payment.PaymentMessages.Outcome;
import dev.distributedorders.payment.PaymentMessages.Result;
import dev.distributedorders.payment.PaymentMessages.Scenario;
import dev.distributedorders.payment.PaymentMessages.Source;
import dev.distributedorders.payment.PaymentMessages.Status;
import dev.distributedorders.payment.PaymentMessages.View;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class PaymentProcessor {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    PaymentProcessor(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional
    void process(Command command, Source source) {
        var request = command.payload();
        var amount = request.amount().setScale(2);
        var requestHash = hash(amount.toPlainString() + "|" + request.currency() + "|" + request.scenario());
        var commandHash = hash(command.orderId() + "|" + command.correlationId() + "|" + command.causationId()
                + "|" + command.occurredAt() + "|" + requestHash);
        int received = jdbc.update("""
                INSERT INTO payment_inbox (event_id, order_id, command_hash) VALUES (?, ?, ?)
                ON CONFLICT (event_id) DO NOTHING
                """, command.eventId(), command.orderId(), commandHash);
        if (received == 0) {
            var previous = jdbc.queryForObject("SELECT command_hash FROM payment_inbox WHERE event_id = ?",
                    String.class, command.eventId());
            if (!commandHash.equals(previous)) {
                quarantine(source, "Event ID reused with different payment command");
            }
            return;
        }
        var status = switch (request.scenario()) {
            case APPROVE -> Status.APPROVED;
            case DECLINE -> Status.DECLINED;
            case TRANSIENT_ONCE -> Status.RETRY_PENDING;
        };
        var operationId = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO payment_operations (operation_id, order_id, amount, currency, scenario, request_hash,
                    status, attempts, correlation_id, command_id, next_attempt_at, traceparent)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?, CASE WHEN ? = 'RETRY_PENDING' THEN now() + interval '1 second' ELSE NULL END, ?)
                ON CONFLICT (order_id) DO NOTHING
                """, operationId, command.orderId(), amount, request.currency(), request.scenario().name(), requestHash,
                status.name(), command.correlationId(), command.eventId(), status.name(), TraceHeaders.current());
        if (inserted == 0) {
            var previous = jdbc.queryForObject("SELECT request_hash FROM payment_operations WHERE order_id = ?",
                    String.class, command.orderId());
            if (!requestHash.equals(previous)) {
                quarantine(source, "Order already has a different payment request");
            }
            return;
        }
        if (status != Status.RETRY_PENDING) {
            emit(operationId, command.orderId(), amount, request.currency(), status, command.correlationId(), command.eventId());
        }
    }

    @Transactional
    boolean retryOne() {
        var rows = jdbc.query("""
                SELECT operation_id, order_id, amount, currency, correlation_id, command_id FROM payment_operations
                WHERE status = 'RETRY_PENDING' AND next_attempt_at <= now()
                ORDER BY next_attempt_at FOR UPDATE SKIP LOCKED LIMIT 1
                """, (rs, row) -> new Pending(rs.getObject("operation_id", UUID.class), rs.getObject("order_id", UUID.class),
                rs.getBigDecimal("amount"), rs.getString("currency"), rs.getObject("correlation_id", UUID.class),
                rs.getObject("command_id", UUID.class)));
        if (rows.isEmpty()) {
            return false;
        }
        var pending = rows.getFirst();
        jdbc.update("""
                UPDATE payment_operations SET status = 'APPROVED', attempts = 2, next_attempt_at = NULL, updated_at = now()
                WHERE operation_id = ?
                """, pending.operationId());
        emit(pending.operationId(), pending.orderId(), pending.amount(), pending.currency(), Status.APPROVED,
                pending.correlationId(), pending.commandId());
        return true;
    }

    @Transactional(readOnly = true)
    Optional<View> find(UUID orderId) {
        return jdbc.query("""
                SELECT operation_id, order_id, amount, currency, status, attempts, updated_at
                FROM payment_operations WHERE order_id = ?
                """, (rs, row) -> new View(rs.getObject("operation_id", UUID.class), rs.getObject("order_id", UUID.class),
                rs.getBigDecimal("amount"), rs.getString("currency"), Status.valueOf(rs.getString("status")),
                rs.getInt("attempts"), rs.getTimestamp("updated_at").toInstant()), orderId).stream().findFirst();
    }

    @Transactional
    public void quarantine(Source source, String reason) {
        jdbc.update("""
                INSERT INTO rejected_messages (topic, partition_id, record_offset, reason) VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, source.topic(), source.partition(), source.offset(), reason);
    }

    private void emit(UUID operationId, UUID orderId, BigDecimal amount, String currency, Status status,
                      UUID correlationId, UUID commandId) {
        var type = status == Status.APPROVED ? "PaymentApproved" : "PaymentDeclined";
        var outcome = new Outcome(UUID.randomUUID(), type, 1, Instant.now(), correlationId, commandId, orderId,
                new Result(operationId, amount, currency, status));
        jdbc.update("""
                INSERT INTO payment_outbox (event_id, order_id, event_type, payload, traceparent)
                SELECT ?, order_id, ?, ?, traceparent FROM payment_operations WHERE order_id = ?
                """, outcome.eventId(), type, mapper.writeValueAsString(outcome), orderId);
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private record Pending(UUID operationId, UUID orderId, BigDecimal amount, String currency,
                           UUID correlationId, UUID commandId) {}
}
