package dev.distributedorders.inventory;

import dev.distributedorders.inventory.InventoryMessages.Command;
import dev.distributedorders.inventory.InventoryMessages.Item;
import dev.distributedorders.inventory.InventoryMessages.Payload;
import dev.distributedorders.inventory.InventoryMessages.Source;
import java.time.Duration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"inventory.outbox.enabled=false", "spring.datasource.hikari.connection-timeout=2000"})
class InventoryIntegrationTest {
    private static final AtomicLong OFFSET = new AtomicLong();

    private static class Infrastructure {
        static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.6");
        static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:4.0.2"));
        static {
            POSTGRES.start();
            KAFKA.start();
            try (var admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
                admin.createTopics(List.of(new NewTopic(InventoryMessages.COMMAND_TOPIC, 1, (short) 1),
                        new NewTopic(InventoryMessages.COMMAND_TOPIC + ".dlt", 1, (short) 1),
                        new NewTopic(InventoryMessages.OUTCOME_TOPIC, 1, (short) 1))).all().get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("Cannot create test topics", e);
            }
        }
    }

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", Infrastructure.POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", Infrastructure.POSTGRES::getUsername);
        properties.add("spring.datasource.password", Infrastructure.POSTGRES::getPassword);
        properties.add("spring.kafka.bootstrap-servers", Infrastructure.KAFKA::getBootstrapServers);
    }

    @AfterAll
    static void stopInfrastructure() {
        Infrastructure.KAFKA.stop();
        Infrastructure.POSTGRES.stop();
    }

    @Autowired InventoryProcessor processor;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;

    @Test
    void listsPersistedStockAndReservationsWithBounds() throws Exception {
        var order = UUID.randomUUID();
        process(reserve(order, new Item("BOOK_1", 2)));
        var stock = get("/inventory/stock?page=0&size=2");
        assertThat(stock.statusCode()).isEqualTo(200);
        var page = mapper.readTree(stock.body());
        assertThat(page.path("items").size()).isEqualTo(2);
        assertThat(page.path("total").asLong()).isEqualTo(3);
        assertThat(get("/inventory/stock?page=1&size=2").statusCode()).isEqualTo(200);
        assertThat(get("/inventory/reservations").body()).contains(order.toString(), "\"RESERVED\"");
        assertThat(get("/inventory/summary").body()).contains("\"availableUnits\":173", "\"reservationCount\":1");
        assertThat(get("/inventory/stock?size=101").statusCode()).isEqualTo(400);
        assertThat(get("/inventory/reservations?page=-1").statusCode()).isEqualTo(400);
    }

    private HttpResponse<String> get(String path) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    @BeforeEach
    void resetIsolatedDatabase() {
        jdbc.execute("TRUNCATE inventory_outbox, inventory_inbox, rejected_messages, reservation_items, reservations");
        jdbc.update("UPDATE stock SET available = CASE sku WHEN 'BOOK_1' THEN 100 WHEN 'PEN_1' THEN 50 ELSE 25 END");
    }

    @Test
    void concurrentReservationsNeverOversell() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<CompletableFuture<Void>>();
            for (int i = 0; i < 20; i++) {
                var command = reserve(UUID.randomUUID(), new Item("BOOK_1", 10));
                futures.add(CompletableFuture.runAsync(() -> process(command), executor));
            }
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        }
        assertThat(stock("BOOK_1")).isZero();
        assertThat(count("SELECT count(*) FROM reservations WHERE status = 'RESERVED'")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM reservations WHERE status = 'REJECTED'")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM inventory_outbox")).isEqualTo(20);
    }

    @Test
    void malformedCommandGoesToDeadLetterWithSourceMetadata() throws Exception {
        var key = UUID.randomUUID().toString();
        kafka.send(InventoryMessages.COMMAND_TOPIC, key, "{broken").get(15, TimeUnit.SECONDS);
        var dead = deadLetter(key);
        assertThat(dead.value()).isEqualTo("{broken");
        assertThat(new String(dead.headers().lastHeader("source-topic").value(), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(InventoryMessages.COMMAND_TOPIC);
        assertThat(count("SELECT count(*) FROM rejected_messages")).isGreaterThanOrEqualTo(1);
    }

    @Test
    void failedCompensationCanBeReplayedWithoutReleasingTwice() throws Exception {
        var order = UUID.randomUUID();
        process(reserve(order, new Item("BOOK_1", 2)));
        var release = release(order);
        var json = mapper.writeValueAsString(release);
        jdbc.execute("ALTER TABLE inventory_outbox ADD CONSTRAINT test_release_failure CHECK (false) NOT VALID");
        try {
            kafka.send(InventoryMessages.COMMAND_TOPIC, order.toString(), json).get(15, TimeUnit.SECONDS);
            deadLetter(order.toString());
        } finally {
            jdbc.execute("ALTER TABLE inventory_outbox DROP CONSTRAINT test_release_failure");
        }
        assertThat(stock("BOOK_1")).isEqualTo(98);
        kafka.send(InventoryMessages.COMMAND_TOPIC, order.toString(), json).get(15, TimeUnit.SECONDS);
        kafka.send(InventoryMessages.COMMAND_TOPIC, order.toString(), json).get(15, TimeUnit.SECONDS);
        await(() -> stock("BOOK_1") == 100);
        assertThat(count("SELECT count(*) FROM inventory_outbox")).isEqualTo(2);
    }

    @Test
    void databaseOutageLeavesCommandRecoverable() throws Exception {
        var order = UUID.randomUUID();
        var json = mapper.writeValueAsString(reserve(order, new Item("BOOK_1", 3)));
        String database = Infrastructure.POSTGRES.getDatabaseName();
        String adminUrl = Infrastructure.POSTGRES.getJdbcUrl().replace("/" + database, "/postgres");
        try (var admin = java.sql.DriverManager.getConnection(adminUrl, Infrastructure.POSTGRES.getUsername(),
                Infrastructure.POSTGRES.getPassword()); var statement = admin.createStatement()) {
            statement.execute("ALTER DATABASE \"" + database + "\" ALLOW_CONNECTIONS false");
            try {
                statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + database + "'");
                kafka.send(InventoryMessages.COMMAND_TOPIC, order.toString(), json).get(15, TimeUnit.SECONDS);
                deadLetter(order.toString());
            } finally {
                statement.execute("ALTER DATABASE \"" + database + "\" ALLOW_CONNECTIONS true");
            }
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        boolean restored = false;
        while (System.nanoTime() < deadline && !restored) {
            try {
                restored = Integer.valueOf(1).equals(jdbc.queryForObject("SELECT 1", Integer.class));
            } catch (org.springframework.dao.DataAccessException e) {
                Thread.sleep(500);
            }
        }
        assertThat(restored).isTrue();
        kafka.send(InventoryMessages.COMMAND_TOPIC, order.toString(), json).get(15, TimeUnit.SECONDS);
        await(() -> stock("BOOK_1") == 97);
        kafka.send(InventoryMessages.COMMAND_TOPIC, order.toString(), json).get(15, TimeUnit.SECONDS);
        assertThat(count("SELECT count(*) FROM inventory_outbox")).isEqualTo(1);
    }

    private org.apache.kafka.clients.consumer.ConsumerRecord<String, String> deadLetter(String key) throws Exception {
        var config = Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.KAFKA.getBootstrapServers(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            var partition = new TopicPartition(InventoryMessages.COMMAND_TOPIC + ".dlt", 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) return record;
                }
            }
        }
        throw new AssertionError("Dead letter not received for " + key);
    }

    @Test
    void duplicateReserveAndReleaseChangeStockOnlyOnce() {
        var order = UUID.randomUUID();
        var reserve = reserve(order, new Item("BOOK_1", 2));
        process(reserve);
        process(reserve);
        process(reserve(order, new Item("BOOK_1", 2)));
        assertThat(stock("BOOK_1")).isEqualTo(98);
        var release = release(order);
        process(release);
        process(release);
        process(release(order));
        assertThat(stock("BOOK_1")).isEqualTo(100);
        assertThat(count("SELECT count(*) FROM inventory_outbox")).isEqualTo(2);
        process(reserve(order, new Item("BOOK_1", 2)));
        assertThat(stock("BOOK_1")).isEqualTo(100);
    }

    @Test
    void multiItemRejectionAndDatabaseFailureLeaveStockUnchanged() {
        process(reserve(UUID.randomUUID(), new Item("BOOK_1", 2), new Item("PEN_1", 51)));
        assertThat(stock("BOOK_1")).isEqualTo(100);
        assertThat(stock("PEN_1")).isEqualTo(50);
        assertThat(count("SELECT count(*) FROM reservations WHERE status = 'REJECTED'")).isEqualTo(1);

        jdbc.execute("ALTER TABLE inventory_outbox ADD CONSTRAINT test_reject_outcome CHECK (false) NOT VALID");
        try {
            var command = reserve(UUID.randomUUID(), new Item("BOOK_1", 2), new Item("PEN_1", 3));
            assertThatThrownBy(() -> process(command)).isInstanceOf(RuntimeException.class);
            assertThat(stock("BOOK_1")).isEqualTo(100);
            assertThat(stock("PEN_1")).isEqualTo(50);
            assertThat(count("SELECT count(*) FROM inventory_inbox")).isEqualTo(1);
        } finally {
            jdbc.execute("ALTER TABLE inventory_outbox DROP CONSTRAINT test_reject_outcome");
        }
    }

    @Test
    void consumesKafkaCommandAndPublishesOutcome() throws Exception {
        var order = UUID.randomUUID();
        var command = reserve(order, new Item("BOOK_1", 4));
        var json = mapper.writeValueAsString(command);
        kafka.send(InventoryMessages.COMMAND_TOPIC, order.toString(), json).get(15, TimeUnit.SECONDS);
        kafka.send(InventoryMessages.COMMAND_TOPIC, order.toString(), json).get(15, TimeUnit.SECONDS);
        await(() -> count("SELECT count(*) FROM inventory_outbox") == 1);
        try (var admin = Admin.create(Map.of("bootstrap.servers", Infrastructure.KAFKA.getBootstrapServers()))) {
            await(() -> {
                try {
                    var offsets = admin.listConsumerGroupOffsets("inventory-commands-v1").partitionsToOffsetAndMetadata()
                            .get(3, TimeUnit.SECONDS);
                    var offset = offsets.get(new TopicPartition(InventoryMessages.COMMAND_TOPIC, 0));
                    return offset != null && offset.offset() >= 2;
                } catch (Exception e) {
                    return false;
                }
            });
        }
        assertThat(stock("BOOK_1")).isEqualTo(96);
        assertThat(new InventoryOutboxRelay(jdbc, kafka).publishOne()).isTrue();
        assertThat(count("SELECT count(*) FROM inventory_outbox WHERE published_at IS NOT NULL")).isEqualTo(1);

        var config = new HashMap<String, Object>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.KAFKA.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, UUID.randomUUID().toString());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            var partition = new TopicPartition(InventoryMessages.OUTCOME_TOPIC, 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            var outcomes = new ArrayList<InventoryMessages.Outcome>();
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (outcomes.isEmpty() && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(record -> outcomes.add(mapper.readValue(record.value(), InventoryMessages.Outcome.class)));
            }
            assertThat(outcomes).hasSize(1);
            assertThat(outcomes.getFirst().eventType()).isEqualTo("InventoryReserved");
            assertThat(outcomes.getFirst().causationId()).isEqualTo(command.eventId());
            assertThat(outcomes.getFirst().orderId()).isEqualTo(order);
        }
    }

    private Command reserve(UUID order, Item... items) {
        return new Command(UUID.randomUUID(), "ReserveInventory", 1, Instant.now(), order, null, order, new Payload(List.of(items)));
    }

    private Command release(UUID order) {
        return new Command(UUID.randomUUID(), "ReleaseInventory", 1, Instant.now(), order, null, order, new Payload(null));
    }

    private void process(Command command) {
        processor.process(command, new Source(InventoryMessages.COMMAND_TOPIC, 0, OFFSET.incrementAndGet()));
    }

    private int stock(String sku) {
        return jdbc.queryForObject("SELECT available FROM stock WHERE sku = ?", Integer.class, sku);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
