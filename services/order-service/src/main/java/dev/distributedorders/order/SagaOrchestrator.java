package dev.distributedorders.order;

import dev.distributedorders.order.OrderModels.OrderStatus;
import dev.distributedorders.order.SagaMessages.Incoming;
import dev.distributedorders.order.SagaMessages.Outgoing;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SagaOrchestrator {
    private static final Logger log = LoggerFactory.getLogger(SagaOrchestrator.class);
    private final JdbcTemplate jdbc;
    private final OrderRepository orders;
    private final OutboxRepository outbox;
    private final String paymentScenario;

    SagaOrchestrator(JdbcTemplate jdbc, OrderRepository orders, OutboxRepository outbox,
                     @Value("${saga.payment-scenario:APPROVE}") String paymentScenario) {
        if (!List.of("APPROVE", "DECLINE", "TRANSIENT_ONCE").contains(paymentScenario)) {
            throw new IllegalArgumentException("Invalid saga payment scenario");
        }
        this.jdbc = jdbc;
        this.orders = orders;
        this.outbox = outbox;
        this.paymentScenario = paymentScenario;
    }

    @Transactional
    void accept(Incoming event, String fingerprint) {
        // Serialize all transitions for an order, including reconciliation.
        var statuses = jdbc.query("SELECT status FROM orders WHERE id = ? FOR UPDATE",
                (rs, row) -> OrderStatus.valueOf(rs.getString(1)), event.orderId());
        int inserted = jdbc.update("""
                INSERT INTO saga_inbox (event_id, order_id, fingerprint, disposition)
                VALUES (?, ?, ?, 'RECEIVED') ON CONFLICT DO NOTHING
                """, event.eventId(), event.orderId(), fingerprint);
        if (inserted == 0) {
            // Preserve the original evidence if an ID is reused with different content.
            var previous = jdbc.queryForObject("SELECT fingerprint FROM saga_inbox WHERE event_id = ?",
                    String.class, event.eventId());
            if (!fingerprint.equals(previous)) {
                jdbc.update("INSERT INTO saga_conflicts (event_id, fingerprint) VALUES (?, ?) ON CONFLICT DO NOTHING",
                        event.eventId(), fingerprint);
            }
            return;
        }
        String disposition = statuses.isEmpty() ? "UNKNOWN_ORDER" : advance(event, statuses.getFirst());
        jdbc.update("UPDATE saga_inbox SET disposition = ? WHERE event_id = ?", disposition, event.eventId());
    }

    private String advance(Incoming event, OrderStatus status) {
        var id = event.orderId();
        if (!id.equals(event.correlationId())) return "INVALID_CORRELATION";
        if ("OrderSubmitted".equals(event.eventType()) && status == OrderStatus.PENDING) {
            var original = jdbc.query("SELECT event_id FROM event_outbox WHERE order_id = ? AND event_type = 'OrderSubmitted'",
                    (rs, row) -> rs.getObject(1, UUID.class), id);
            if (original.isEmpty() || !original.getFirst().equals(event.eventId())) return "INVALID_CAUSE";
            int created = jdbc.update("INSERT INTO order_sagas (order_id) VALUES (?) ON CONFLICT DO NOTHING", id);
            if (created == 0) return "STALE";
            var order = orders.findById(id).orElseThrow();
            var items = order.items().stream().map(i -> Map.of("sku", i.sku(), "quantity", i.quantity())).toList();
            command(event, "ReserveInventory", "inventory.commands.v1", Map.of("items", items), false);
            return "APPLIED";
        }
        var expected = jdbc.query("SELECT expected_command_id FROM order_sagas WHERE order_id = ?",
                (rs, row) -> rs.getObject(1, UUID.class), id);
        if (expected.isEmpty() || event.causationId() == null || !event.causationId().equals(expected.getFirst())) {
            return "STALE_OR_UNEXPECTED";
        }
        if (status == OrderStatus.PENDING && "InventoryReserved".equals(event.eventType())) {
            transition(id, status, OrderStatus.INVENTORY_RESERVED, event.eventId());
            transition(id, OrderStatus.INVENTORY_RESERVED, OrderStatus.PAYMENT_PENDING, event.eventId());
            var order = orders.findById(id).orElseThrow();
            command(event, "ProcessPayment", "payment.commands.v1",
                    Map.of("amount", order.total(), "currency", order.currency(), "scenario", paymentScenario), true);
        } else if (status == OrderStatus.PENDING && "InventoryRejected".equals(event.eventType())) {
            finish(event, status, OrderStatus.REJECTED, "OrderRejected");
        } else if (status == OrderStatus.PAYMENT_PENDING && "PaymentApproved".equals(event.eventType())) {
            finish(event, status, OrderStatus.CONFIRMED, "OrderConfirmed");
        } else if (status == OrderStatus.PAYMENT_PENDING && "PaymentDeclined".equals(event.eventType())) {
            transition(id, status, OrderStatus.COMPENSATING, event.eventId());
            command(event, "ReleaseInventory", "inventory.commands.v1", Map.of(), false);
        } else if (status == OrderStatus.COMPENSATING && "InventoryReleased".equals(event.eventType())) {
            finish(event, status, OrderStatus.CANCELLED, "OrderCancelled");
        } else {
            return "STALE_OR_UNEXPECTED";
        }
        return "APPLIED";
    }

    private void command(Incoming cause, String type, String topic, Object payload, boolean reconcile) {
        var id = UUID.randomUUID();
        var event = new Outgoing(id, type, 1, Instant.now(), cause.orderId(), cause.eventId(), cause.orderId(), payload);
        outbox.enqueue(id, cause.orderId(), type, topic, event);
        jdbc.update("""
                UPDATE order_sagas SET expected_command_id = ?, updated_at = now(),
                    next_reconcile_at = CASE WHEN ? THEN now() + interval '30 seconds' ELSE NULL END
                WHERE order_id = ?
                """, id, reconcile, cause.orderId());
    }

    private void transition(UUID id, OrderStatus from, OrderStatus to, UUID cause) {
        jdbc.update("UPDATE orders SET status = ? WHERE id = ?", to.name(), id);
        jdbc.update("INSERT INTO saga_transitions (order_id, from_status, to_status, cause_event_id) VALUES (?, ?, ?, ?)",
                id, from.name(), to.name(), cause);
        log.atInfo().addKeyValue("orderId", id).addKeyValue("fromStatus", from)
                .addKeyValue("toStatus", to).addKeyValue("causeEventId", cause).log("Order saga transition");
    }

    private void finish(Incoming cause, OrderStatus from, OrderStatus to, String type) {
        transition(cause.orderId(), from, to, cause.eventId());
        jdbc.update("UPDATE order_sagas SET next_reconcile_at = NULL, updated_at = now() WHERE order_id = ?", cause.orderId());
        var id = UUID.randomUUID();
        var event = new Outgoing(id, type, 1, Instant.now(), cause.orderId(), cause.eventId(), cause.orderId(),
                Map.of("status", to.name()));
        outbox.enqueue(id, cause.orderId(), type, "orders.outcomes.v1", event);
    }
}
