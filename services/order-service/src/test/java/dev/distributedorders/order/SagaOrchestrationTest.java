package dev.distributedorders.order;

import dev.distributedorders.order.OrderModels.CreateOrderRequest;
import dev.distributedorders.order.OrderModels.OrderItem;
import dev.distributedorders.order.OrderModels.OrderStatus;
import dev.distributedorders.order.SagaMessages.Incoming;
import dev.distributedorders.observability.OperationalMetrics.MetricsSampler;
import io.micrometer.core.instrument.MeterRegistry;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.slf4j.MDC;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"outbox.relay.enabled=false", "saga.messaging.enabled=false"})
class SagaOrchestrationTest extends PostgresIntegrationTest {
    @Autowired OrderService orders;
    @Autowired SagaOrchestrator saga;
    @Autowired JdbcTemplate jdbc;
    @Autowired NotificationDelivery notifications;
    @Autowired ReconciliationQueue queue;
    @Autowired ObjectMapper mapper;
    @Autowired RecoveryMonitor monitor;
    @Autowired MetricsSampler metrics;
    @Autowired MeterRegistry registry;

    @Test
    void confirmsAndIgnoresDuplicateAndStaleOutcomes() {
        var id = create();
        var submitted = submitted(id);
        accept(submitted);
        var reserve = command(id);
        accept(submitted);
        var reserved = outcome(id, reserve, "InventoryReserved");
        accept(reserved);
        assertThat(orders.find(id).status()).isEqualTo(OrderStatus.PAYMENT_PENDING);
        var payment = command(id);
        accept(reserved);
        accept(outcome(id, reserve, "InventoryRejected"));
        accept(outcome(id, payment, "PaymentApproved"));
        assertThat(orders.find(id).status()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(count(id, "OrderConfirmed")).isEqualTo(1);
        assertThat(count(id, "ProcessPayment")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM saga_transitions WHERE order_id = ?",
                Integer.class, id)).isEqualTo(3);
        var notification = outcome(id, payment, "OrderConfirmed");
        notifications.record(notification);
        notifications.record(notification);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries WHERE order_id = ?",
                Integer.class, id)).isEqualTo(1);
    }

    @Test
    void rejectsInsufficientStock() {
        var id = create();
        accept(submitted(id));
        accept(outcome(id, command(id), "InventoryRejected"));
        assertThat(orders.find(id).status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(count(id, "ProcessPayment")).isZero();
    }

    @Test
    void waitsForReleaseAfterDeclineAndRejectsStalePayment() {
        var id = create();
        accept(submitted(id));
        accept(outcome(id, command(id), "InventoryReserved"));
        var payment = command(id);
        accept(outcome(id, payment, "PaymentDeclined"));
        assertThat(orders.find(id).status()).isEqualTo(OrderStatus.COMPENSATING);
        var release = command(id);
        accept(outcome(id, payment, "PaymentApproved"));
        assertThat(orders.find(id).status()).isEqualTo(OrderStatus.COMPENSATING);
        accept(outcome(id, release, "InventoryReleased"));
        assertThat(orders.find(id).status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(count(id, "OrderCancelled")).isEqualTo(1);
    }

    @Test
    void ambiguousPaymentRemainsPendingAcrossFreshReads() {
        var id = create();
        accept(submitted(id));
        accept(outcome(id, command(id), "InventoryReserved"));
        assertThat(orders.find(id).status()).isEqualTo(OrderStatus.PAYMENT_PENDING);
        assertThat(jdbc.queryForObject("SELECT next_reconcile_at IS NOT NULL FROM order_sagas WHERE order_id = ?",
                Boolean.class, id)).isTrue();
        assertThat(count(id, "ReleaseInventory")).isZero();
        accept(outcome(id, command(id), "PaymentApproved"));
        assertThat(orders.find(id).status()).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test
    void reconcilesOnlyWhenPaymentIsDefinitive() throws Exception {
        var id = create();
        accept(submitted(id));
        accept(outcome(id, command(id), "InventoryReserved"));
        var available = new AtomicBoolean(false);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/payments/" + id, exchange -> {
            byte[] body = (available.get()
                    ? "{\"operationId\":\"" + UUID.randomUUID() + "\",\"orderId\":\"" + id
                        + "\",\"amount\":39.80,\"currency\":\"BRL\",\"status\":\"APPROVED\",\"attempts\":2,\"updatedAt\":\"2026-01-01T00:00:00Z\"}"
                    : "{}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(available.get() ? 200 : 404, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            due(id);
            try (var reconciler = new PaymentReconciler(queue, saga, mapper, url)) {
                reconciler.reconcile();
            }
            assertThat(orders.find(id).status()).isEqualTo(OrderStatus.PAYMENT_PENDING);
            available.set(true);
            due(id);
            try (var reconciler = new PaymentReconciler(queue, saga, mapper, url)) {
                reconciler.reconcile();
            }
            assertThat(orders.find(id).status()).isEqualTo(OrderStatus.CONFIRMED);
            assertThat(count(id, "OrderConfirmed")).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void recordsAndResolvesStalledCompensation() {
        var id = create();
        accept(submitted(id));
        accept(outcome(id, command(id), "InventoryReserved"));
        accept(outcome(id, command(id), "PaymentDeclined"));
        jdbc.update("UPDATE order_sagas SET updated_at = now() - interval '1 minute' WHERE order_id = ?", id);
        monitor.inspect();
        assertThat(jdbc.queryForObject("""
                SELECT resolved_at IS NULL FROM recovery_incidents WHERE order_id = ? AND kind = 'COMPENSATION_STALLED'
                """, Boolean.class, id)).isTrue();
        accept(outcome(id, command(id), "InventoryReleased"));
        monitor.inspect();
        assertThat(jdbc.queryForObject("""
                SELECT resolved_at IS NOT NULL FROM recovery_incidents WHERE order_id = ? AND kind = 'COMPENSATION_STALLED'
                """, Boolean.class, id)).isTrue();
    }

    @Test
    void samplesPersistedMetricsAndCarriesTraceThroughOutbox() {
        String trace = "0123456789abcdef0123456789abcdef";
        String span = "0123456789abcdef";
        UUID id;
        try (var traceId = MDC.putCloseable("traceId", trace); var spanId = MDC.putCloseable("spanId", span)) {
            id = create();
        }
        assertThat(jdbc.queryForObject("SELECT traceparent FROM event_outbox WHERE order_id = ?", String.class, id))
                .isEqualTo("00-" + trace + "-" + span + "-01");
        metrics.sample();
        assertThat(registry.get("observability.database.sample").gauge().value()).isEqualTo(1);
        assertThat(registry.get("outbox.pending").gauge().value()).isGreaterThanOrEqualTo(1);
        double confirmed = jdbc.queryForObject("SELECT count(*) FROM orders WHERE status = 'CONFIRMED'", Double.class);
        assertThat(registry.get("orders.completed").tag("status", "confirmed").gauge().value()).isEqualTo(confirmed);
    }

    private void due(UUID id) {
        jdbc.update("UPDATE order_sagas SET next_reconcile_at = now() - interval '1 second' WHERE order_id = ?", id);
    }

    private UUID create() {
        return orders.create(UUID.randomUUID().toString(), new CreateOrderRequest("BRL",
                List.of(new OrderItem("BOOK_1", 2, new BigDecimal("19.90"))))).id();
    }

    private Incoming submitted(UUID id) {
        var eventId = jdbc.queryForObject("SELECT event_id FROM event_outbox WHERE order_id = ? AND event_type = 'OrderSubmitted'",
                UUID.class, id);
        return new Incoming(eventId, "OrderSubmitted", 1, Instant.now(), id, null, id, null);
    }

    private UUID command(UUID id) {
        return jdbc.queryForObject("SELECT expected_command_id FROM order_sagas WHERE order_id = ?", UUID.class, id);
    }

    private Incoming outcome(UUID id, UUID cause, String type) {
        return new Incoming(UUID.randomUUID(), type, 1, Instant.now(), id, cause, id, null);
    }

    private void accept(Incoming event) {
        saga.accept(event, event.toString());
    }

    private int count(UUID id, String type) {
        return jdbc.queryForObject("SELECT count(*) FROM event_outbox WHERE order_id = ? AND event_type = ?",
                Integer.class, id, type);
    }
}
