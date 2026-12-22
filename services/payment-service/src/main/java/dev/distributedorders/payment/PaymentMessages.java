package dev.distributedorders.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

final class PaymentMessages {
    static final String COMMAND_TOPIC = "payment.commands.v1";
    static final String OUTCOME_TOPIC = "payment.outcomes.v1";

    private PaymentMessages() {}

    enum Scenario { APPROVE, DECLINE, TRANSIENT_ONCE }
    enum Status { APPROVED, DECLINED, RETRY_PENDING }

    record Command(UUID eventId, String eventType, int schemaVersion, Instant occurredAt,
                   UUID correlationId, UUID causationId, UUID orderId, Request payload) {}
    record Request(BigDecimal amount, String currency, Scenario scenario) {}
    record Outcome(UUID eventId, String eventType, int schemaVersion, Instant occurredAt,
                   UUID correlationId, UUID causationId, UUID orderId, Result payload) {}
    record Result(UUID operationId, BigDecimal amount, String currency, Status status) {}
    record View(UUID operationId, UUID orderId, BigDecimal amount, String currency,
                Status status, int attempts, Instant updatedAt) {}
    record Source(String topic, int partition, long offset) {}
}
