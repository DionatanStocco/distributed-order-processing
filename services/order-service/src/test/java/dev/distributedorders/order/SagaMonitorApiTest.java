package dev.distributedorders.order;

import dev.distributedorders.order.SagaMessages.Incoming;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("demo")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"outbox.relay.enabled=false", "saga.messaging.enabled=false"})
class SagaMonitorApiTest extends PostgresIntegrationTest {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired SagaOrchestrator saga;
    @Autowired ObjectMapper mapper;
    private static final String BODY = """
            {"currency":"BRL","items":[{"sku":"BOOK_1","quantity":1,"unitPrice":19.90}]}
            """;

    @Test
    void validatesAndPersistsPerOrderScenarios() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var key = UUID.randomUUID().toString();
            var created = client.send(create(key, "DECLINE"), HttpResponse.BodyHandlers.ofString());
            assertThat(created.statusCode()).isEqualTo(202);
            var id = UUID.fromString(mapper.readTree(created.body()).path("id").asString());
            assertThat(client.send(create(key, "DECLINE"), HttpResponse.BodyHandlers.ofString()).body())
                    .isEqualTo(created.body());
            assertThat(client.send(create(key, "TRANSIENT_ONCE"), HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(409);
            assertThat(client.send(create(UUID.randomUUID().toString(), "INVALID"), HttpResponse.BodyHandlers.ofString())
                    .statusCode()).isEqualTo(400);
            assertThat(jdbc.queryForObject("SELECT demo_payment_scenario FROM orders WHERE id = ?", String.class, id))
                    .isEqualTo("DECLINE");
            advance(id, "OrderSubmitted");
            advance(id, "InventoryReserved");
            var payload = jdbc.queryForObject("SELECT payload FROM event_outbox WHERE order_id = ? AND event_type = 'ProcessPayment'",
                    String.class, id);
            assertThat(payload).contains("DECLINE");
        }
    }

    @Test
    void streamsTransitionsAndReconcilesOnReconnect() throws Exception {
        try (var client = HttpClient.newHttpClient(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var created = client.send(create(UUID.randomUUID().toString(), null), HttpResponse.BodyHandlers.ofString());
            var id = UUID.fromString(mapper.readTree(created.body()).path("id").asString());
            var response = client.send(HttpRequest.newBuilder(uri("/orders/" + id + "/saga/stream")).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);
            try (var body = response.body(); var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                assertThat(executor.submit(() -> event(reader)).get(10, TimeUnit.SECONDS)).contains("event:snapshot");
                advance(id, "OrderSubmitted");
                advance(id, "InventoryReserved");
                var transition = executor.submit(() -> event(reader)).get(10, TimeUnit.SECONDS);
                assertThat(transition).contains("event:transition", "INVENTORY_RESERVED", "id:");
                advance(id, "PaymentDeclined");
                advance(id, "InventoryReleased");
            }
            var snapshot = client.send(HttpRequest.newBuilder(uri("/orders/" + id + "/saga")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            var json = mapper.readTree(snapshot.body());
            assertThat(json.path("status").asString()).isEqualTo("CANCELLED");
            assertThat(json.path("transitions").size()).isEqualTo(4);
            var reconnect = client.send(HttpRequest.newBuilder(uri("/orders/" + id + "/saga/stream"))
                    .header("Last-Event-ID", "1").GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(reconnect.body()).contains("event:snapshot", "CANCELLED");
            assertThat(client.send(HttpRequest.newBuilder(uri("/orders/" + UUID.randomUUID() + "/saga")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
        }
    }

    private void advance(UUID id, String type) {
        UUID cause = type.equals("OrderSubmitted") ?
                jdbc.queryForObject("SELECT event_id FROM event_outbox WHERE order_id = ? AND event_type = 'OrderSubmitted'", UUID.class, id) :
                jdbc.queryForObject("SELECT expected_command_id FROM order_sagas WHERE order_id = ?", UUID.class, id);
        var event = new Incoming(type.equals("OrderSubmitted") ? cause : UUID.randomUUID(), type, 1,
                Instant.now(), id, type.equals("OrderSubmitted") ? null : cause, id, null);
        saga.accept(event, event.toString());
    }

    private String event(BufferedReader reader) throws Exception {
        var result = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            result.append(line).append('\n');
            if (line.isEmpty() && result.indexOf("event:") >= 0) return result.toString();
        }
        return result.toString();
    }

    private HttpRequest create(String key, String scenario) {
        var builder = HttpRequest.newBuilder(uri("/orders")).header("Content-Type", "application/json")
                .header("Idempotency-Key", key);
        if (scenario != null) builder.header("X-Demo-Payment-Scenario", scenario);
        return builder.POST(HttpRequest.BodyPublishers.ofString(BODY)).build();
    }

    private URI uri(String path) { return URI.create("http://localhost:" + port + path); }
}
