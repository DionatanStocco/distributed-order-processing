package dev.distributedorders.order;

import dev.distributedorders.order.SagaMessages.Incoming;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "saga.messaging.enabled", havingValue = "true", matchIfMissing = true)
class PaymentReconciler implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(PaymentReconciler.class);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ReconciliationQueue queue;
    private final SagaOrchestrator saga;
    private final ObjectMapper mapper;
    private final String baseUrl;

    PaymentReconciler(ReconciliationQueue queue, SagaOrchestrator saga, ObjectMapper mapper,
                      @Value("${saga.payment-url}") String baseUrl) {
        this.queue = queue;
        this.saga = saga;
        this.mapper = mapper;
        this.baseUrl = baseUrl;
    }

    @Scheduled(fixedDelay = 10000)
    void reconcile() {
        for (var pending : queue.claim()) {
            try {
                var request = HttpRequest.newBuilder(URI.create(baseUrl + "/payments/" + pending.orderId()))
                        .timeout(Duration.ofSeconds(5)).GET().build();
                var response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) continue;
                var payment = mapper.readValue(response.body(), PaymentView.class);
                if (!pending.orderId().equals(payment.orderId()) || payment.amount() == null
                        || pending.amount().compareTo(payment.amount()) != 0 || !pending.currency().equals(payment.currency())) {
                    log.warn("Payment reconciliation mismatch for order {}", pending.orderId());
                    continue;
                }
                String type = switch (payment.status()) {
                    case "APPROVED" -> "PaymentApproved";
                    case "DECLINED" -> "PaymentDeclined";
                    default -> null;
                };
                if (type == null) continue;
                var id = UUID.nameUUIDFromBytes(("reconcile:" + pending.commandId() + ":" + type).getBytes(StandardCharsets.UTF_8));
                var event = new Incoming(id, type, 1, Instant.now(), pending.orderId(), pending.commandId(),
                        pending.orderId(), null);
                saga.accept(event, SagaListener.fingerprint(id.toString()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("Payment remains pending for order {}: {}", pending.orderId(), e.getClass().getSimpleName());
            }
        }
    }

    record PaymentView(UUID orderId, BigDecimal amount, String currency, String status) {}

    @Override
    @PreDestroy
    public void close() {
        http.close();
    }
}

@Service
class ReconciliationQueue {
    private final JdbcTemplate jdbc;

    ReconciliationQueue(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    List<Pending> claim() {
        return jdbc.query("""
                WITH due AS (
                    SELECT s.order_id FROM order_sagas s JOIN orders o ON o.id = s.order_id
                    WHERE o.status = 'PAYMENT_PENDING' AND s.next_reconcile_at <= now()
                    ORDER BY s.next_reconcile_at FOR UPDATE OF s SKIP LOCKED LIMIT 20
                )
                UPDATE order_sagas s SET next_reconcile_at = now() + interval '30 seconds'
                FROM due, orders o WHERE s.order_id = due.order_id AND o.id = s.order_id
                RETURNING s.order_id, s.expected_command_id, o.total, o.currency
                """, (rs, row) -> new Pending(rs.getObject("order_id", UUID.class),
                rs.getObject("expected_command_id", UUID.class), rs.getBigDecimal("total"), rs.getString("currency")));
    }

    record Pending(UUID orderId, UUID commandId, BigDecimal amount, String currency) {}
}
