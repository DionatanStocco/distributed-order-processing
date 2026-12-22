package dev.distributedorders.order;

import dev.distributedorders.order.OrderModels.CreateOrderRequest;
import dev.distributedorders.order.OrderModels.OrderItem;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"outbox.relay.enabled=false", "saga.messaging.enabled=false", "recovery.replay.enabled=true"})
class KafkaOutboxTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.6");
    private static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:4.0.2"));

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry properties) {
        POSTGRES.start();
        KAFKA.start();
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired OrderService orders;
    @Autowired OutboxRepository outbox;
    @Autowired KafkaEventPublisher publisher;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired RecoveryController recovery;

    @BeforeAll
    static void createTopic() throws Exception {
        POSTGRES.start();
        KAFKA.start();
        try (var admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(OrderSubmittedEvent.TOPIC, 1, (short) 1),
                    new NewTopic(OrderSubmittedEvent.TOPIC + ".dlt", 1, (short) 1)))
                    .all().get(30, TimeUnit.SECONDS);
        }
    }

    @AfterAll
    static void stopInfrastructure() {
        KAFKA.stop();
        POSTGRES.stop();
    }

    @BeforeEach
    void clearIsolatedDatabase() {
        jdbc.execute("TRUNCATE event_outbox, order_items, orders CASCADE");
    }

    @Test
    void previewsAndAuditsReplayOnlyOnce() throws Exception {
        var order = orders.create(UUID.randomUUID().toString(), request());
        var event = OrderSubmittedEvent.from(order);
        var sent = kafka.send(OrderSubmittedEvent.TOPIC + ".dlt", 0, order.id().toString(),
                mapper.writeValueAsString(event)).get(15, TimeUnit.SECONDS).getRecordMetadata();
        var preview = new RecoveryController.Request(OrderSubmittedEvent.TOPIC, 0, sent.offset(), "tester", "test", false);
        assertThat(recovery.replay(preview).status()).isEqualTo("PREVIEW");
        var execute = new RecoveryController.Request(OrderSubmittedEvent.TOPIC, 0, sent.offset(), "tester", "test", true);
        assertThat(recovery.replay(execute).status()).isEqualTo("SENT");
        assertThatThrownBy(() -> recovery.replay(execute))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recovery_replay_audit WHERE event_id = ? AND status = 'SENT'",
                Integer.class, event.eventId())).isEqualTo(1);
    }

    @Test
    void requeuesOnlyFailedOutboxWithAudit() throws Exception {
        var order = orders.create(UUID.randomUUID().toString(), request());
        var eventId = jdbc.queryForObject("SELECT event_id FROM event_outbox WHERE order_id = ?", UUID.class, order.id());
        jdbc.update("UPDATE event_outbox SET failed_at = now(), failure_count = 5 WHERE event_id = ?", eventId);
        POSTGRES.copyFileToContainer(org.testcontainers.utility.MountableFile.forHostPath(
                Path.of("../../scripts/requeue-outbox.sql").toAbsolutePath().normalize()), "/tmp/requeue-outbox.sql");
        var result = POSTGRES.execInContainer("psql", "-U", POSTGRES.getUsername(), "-d", POSTGRES.getDatabaseName(),
                "-v", "ON_ERROR_STOP=1", "-v", "outbox_table=event_outbox", "-v", "event_id=" + eventId,
                "-v", "operator=tester", "-v", "reason=broker restored", "-v", "execute=true", "-f", "/tmp/requeue-outbox.sql");
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        assertThat(jdbc.queryForObject("SELECT failed_at IS NULL FROM event_outbox WHERE event_id = ?",
                Boolean.class, eventId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT previous_failures FROM outbox_recovery_audit WHERE event_id = ?",
                Integer.class, eventId)).isEqualTo(5);
    }

    @Test
    void rollsBackOrderWhenOutboxInsertFails() {
        jdbc.execute("ALTER TABLE event_outbox ADD CONSTRAINT test_reject_event CHECK (false) NOT VALID");
        try {
            assertThatThrownBy(() -> orders.create("rollback", request())).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM order_items", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM event_outbox", Integer.class)).isZero();
        } finally {
            jdbc.execute("ALTER TABLE event_outbox DROP CONSTRAINT test_reject_event");
        }
    }

    @Test
    void retriesAfterBrokerBecomesAvailable() {
        orders.create("outage", request());
        var factory = new DefaultKafkaProducerFactory<String, String>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "127.0.0.1:1",
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 1000));
        try {
            var unavailable = new OutboxRelay(outbox, new KafkaEventPublisher(new KafkaTemplate<>(factory)));
            assertThat(unavailable.runOnce()).isTrue();
            assertThat(jdbc.queryForObject("SELECT failure_count FROM event_outbox", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT published_at IS NULL FROM event_outbox", Boolean.class)).isTrue();
            jdbc.update("UPDATE event_outbox SET available_at = now() - interval '1 second'");
            assertThat(new OutboxRelay(outbox, publisher).runOnce()).isTrue();
            assertThat(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM event_outbox", Boolean.class)).isTrue();
        } finally {
            factory.destroy();
        }
    }

    @Test
    void republishesSameEventAfterCrashBeforeMarkingPublished() throws Exception {
        var order = orders.create("crash", request());
        var claim = outbox.claim().orElseThrow();
        publisher.publish(claim);
        // Simulate the process dying after Kafka acknowledges and before the database update.
        jdbc.update("UPDATE event_outbox SET lease_until = now() - interval '1 second' WHERE event_id = ?", claim.eventId());
        assertThat(new OutboxRelay(outbox, publisher).runOnce()).isTrue();
        var event = mapper.readValue(claim.payload(), OrderSubmittedEvent.class);
        assertThat(event.eventId()).isEqualTo(claim.eventId());
        assertThat(event.orderId()).isEqualTo(order.id());
        assertThat(event.schemaVersion()).isEqualTo(1);
        assertThat(event.payload().total()).isEqualByComparingTo("39.80");
        assertThat(mapper.readValue(mapper.writeValueAsString(event), OrderSubmittedEvent.class)).isEqualTo(event);
        var schema = mapper.readValue(Files.readString(Path.of("..", "..", "docs", "contracts", "order-submitted-v1.schema.json")), Map.class);
        var json = mapper.readValue(claim.payload(), Map.class);
        assertThat(json.keySet()).containsAll((List<?>) schema.get("required"));
        assertThat(((Map<?, ?>) json.get("payload")).keySet().containsAll(List.of("currency", "total", "items"))).isTrue();

        var config = new HashMap<String, Object>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, UUID.randomUUID().toString());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            var partition = new TopicPartition(OrderSubmittedEvent.TOPIC, 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            var values = new ArrayList<String>();
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (values.size() < 2 && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(record -> {
                    if (order.id().toString().equals(record.key())) {
                        values.add(record.value());
                    }
                });
            }
            assertThat(values).containsExactly(claim.payload(), claim.payload());
        }
    }

    @Test
    void concurrentWorkersClaimOnlyOnce() {
        orders.create("claim", request());
        var attempts = new ArrayList<CompletableFuture<Boolean>>();
        for (int i = 0; i < 8; i++) {
            attempts.add(CompletableFuture.supplyAsync(() -> outbox.claim().isPresent()));
        }
        assertThat(attempts.stream().map(CompletableFuture::join).filter(Boolean::booleanValue).count()).isEqualTo(1);
    }

    private CreateOrderRequest request() {
        return new CreateOrderRequest("BRL", List.of(new OrderItem("BOOK_1", 2, new BigDecimal("19.90"))));
    }
}
