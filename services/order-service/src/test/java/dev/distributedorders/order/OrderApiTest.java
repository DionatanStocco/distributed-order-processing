package dev.distributedorders.order;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"outbox.relay.enabled=false", "saga.messaging.enabled=false"})
class OrderApiTest extends PostgresIntegrationTest {
    private static final String BODY = """
            {"currency":"BRL","items":[{"sku":"BOOK_1","quantity":2,"unitPrice":19.90}]}
            """;
    private static final Pattern ID = Pattern.compile("\\\"id\\\":\\\"([^\\\"]+)\\\"");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    @Test
    void disablesDemoScenariosByDefaultAndRestrictsHealthDetails() throws Exception {
        assertThat(get("/orders/capabilities").body()).contains("\"paymentScenarios\":[]");
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(uri("/orders")).header("Content-Type", "application/json")
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .header("X-Demo-Payment-Scenario", "DECLINE")
                    .POST(HttpRequest.BodyPublishers.ofString(BODY)).build();
            assertThat(client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        }
        var health = mapper.readTree(get("/operations/health").body());
        assertThat(health.size()).isEqualTo(1);
        assertThat(health.path("status").asString()).isNotBlank();
    }

    @Test
    void listsOrdersWithBoundsAndCountsPersistedStatuses() throws Exception {
        var key = UUID.randomUUID().toString();
        var created = send(key, BODY);
        var orderId = id(created.body());
        assertThat(send(key, BODY).body()).isEqualTo(created.body());
        var page = get("/orders?page=0&size=100");
        assertThat(page.statusCode()).isEqualTo(200);
        var json = mapper.readTree(page.body());
        assertThat(json.path("page").asInt()).isZero();
        assertThat(json.path("size").asInt()).isEqualTo(100);
        assertThat(json.path("total").asLong()).isEqualTo(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class));
        assertThat(page.body()).contains(orderId);
        assertThat(get("/orders?page=0&size=1").body()).contains("\"size\":1");
        assertThat(get("/orders?page=-1").statusCode()).isEqualTo(400);
        assertThat(get("/orders?size=101").statusCode()).isEqualTo(400);
        assertThat(get("/orders/summary").body()).contains("\"PENDING\"");
    }

    @Test
    void createsReadsAndReplaysAnOrder() throws Exception {
        var key = UUID.randomUUID().toString();
        var created = send(key, BODY);
        assertThat(created.statusCode()).isEqualTo(202);
        assertThat(created.body()).contains("\"status\":\"PENDING\"", "\"total\":39.80");
        var id = id(created.body());
        var fetched = HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri("/orders/" + id)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(fetched.statusCode()).isEqualTo(200);
        assertThat(fetched.body()).isEqualTo(created.body());
        assertThat(send(key, BODY).body()).isEqualTo(created.body());
        assertThat(send(key, BODY.replace("19.90", "20.00")).statusCode()).isEqualTo(409);
    }

    @Test
    void rejectsInvalidAndMissingOrders() throws Exception {
        assertThat(send(UUID.randomUUID().toString(), BODY.replace("\"quantity\":2", "\"quantity\":0")).statusCode())
                .isEqualTo(400);
        assertThat(send("invalid key", BODY).statusCode()).isEqualTo(400);
        assertThat(send(UUID.randomUUID().toString(), "{broken").statusCode()).isEqualTo(400);
        var missing = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(uri("/orders/" + UUID.randomUUID())).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(missing.statusCode()).isEqualTo(404);
    }

    @Test
    void concurrentRequestsCreateOnlyOneOrder() throws Exception {
        var key = UUID.randomUUID().toString();
        try (var client = HttpClient.newHttpClient()) {
            var responses = new ArrayList<CompletableFuture<HttpResponse<String>>>();
            for (int i = 0; i < 12; i++) {
                responses.add(client.sendAsync(request(key, BODY), HttpResponse.BodyHandlers.ofString()));
            }
            CompletableFuture.allOf(responses.toArray(CompletableFuture[]::new)).join();
            var ids = responses.stream().map(CompletableFuture::join).peek(response ->
                    assertThat(response.statusCode()).isEqualTo(202)).map(response -> id(response.body())).distinct().toList();
            assertThat(ids).hasSize(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE idempotency_key = ?", Integer.class, key))
                    .isEqualTo(1);
        }
    }

    private HttpResponse<String> send(String key, String body) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request(key, body), HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpRequest request(String key, String body) {
        return HttpRequest.newBuilder(uri("/orders")).header("Content-Type", "application/json")
                .header("Idempotency-Key", key).POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private String id(String body) {
        var matcher = ID.matcher(body);
        if (!matcher.find()) {
            throw new AssertionError("Order ID missing from response: " + body);
        }
        return matcher.group(1);
    }
}
