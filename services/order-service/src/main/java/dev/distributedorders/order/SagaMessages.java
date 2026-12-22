package dev.distributedorders.order;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

final class SagaMessages {
    private SagaMessages() {}

    record Incoming(UUID eventId, String eventType, int schemaVersion, Instant occurredAt,
                    UUID correlationId, UUID causationId, UUID orderId, JsonNode payload) {}
    record Outgoing(UUID eventId, String eventType, int schemaVersion, Instant occurredAt,
                    UUID correlationId, UUID causationId, UUID orderId, Object payload) {}
    record Empty() {}
}
