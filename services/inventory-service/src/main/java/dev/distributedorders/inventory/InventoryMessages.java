package dev.distributedorders.inventory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class InventoryMessages {
    static final String COMMAND_TOPIC = "inventory.commands.v1";
    static final String OUTCOME_TOPIC = "inventory.outcomes.v1";

    private InventoryMessages() {}

    record Command(UUID eventId, String eventType, int schemaVersion, Instant occurredAt,
                   UUID correlationId, UUID causationId, UUID orderId, Payload payload) {}
    record Payload(List<Item> items) {}
    record Item(String sku, int quantity) {}
    record Outcome(UUID eventId, String eventType, int schemaVersion, Instant occurredAt,
                   UUID correlationId, UUID causationId, UUID orderId, OutcomePayload payload) {}
    record OutcomePayload(List<Item> items, String reason) {}
    record Source(String topic, int partition, long offset) {}
}
