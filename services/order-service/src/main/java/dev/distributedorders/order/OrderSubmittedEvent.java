package dev.distributedorders.order;

import dev.distributedorders.order.OrderModels.OrderResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

record OrderSubmittedEvent(
        UUID eventId, String eventType, int schemaVersion, Instant occurredAt,
        UUID correlationId, UUID causationId, UUID orderId, Payload payload) {
    static final String TYPE = "OrderSubmitted";
    static final String TOPIC = "orders.submitted.v1";

    static OrderSubmittedEvent from(OrderResponse order) {
        return new OrderSubmittedEvent(UUID.randomUUID(), TYPE, 1, order.createdAt(),
                order.id(), null, order.id(), new Payload(order.currency(), order.total(),
                order.items().stream().map(item -> new Item(item.sku(), item.quantity(), item.unitPrice())).toList()));
    }

    record Payload(String currency, BigDecimal total, List<Item> items) {}
    record Item(String sku, int quantity, BigDecimal unitPrice) {}
}
