package dev.distributedorders.payment;

import dev.distributedorders.payment.PaymentMessages.Command;
import dev.distributedorders.payment.PaymentMessages.Outcome;
import dev.distributedorders.payment.PaymentMessages.Request;
import dev.distributedorders.payment.PaymentMessages.Scenario;
import dev.distributedorders.payment.PaymentMessages.Source;
import dev.distributedorders.payment.PaymentMessages.Status;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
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
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "payment.workers.enabled=false")
class PaymentIntegrationTest {
    private static final AtomicLong OFFSET = new AtomicLong();

    private static class Infrastructure {
        static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.6");
        static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:4.0.2"));
        static {
            POSTGRES.start();
            KAFKA.start();
            try (var admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
                admin.createTopics(List.of(new NewTopic(PaymentMessages.COMMAND_TOPIC, 1, (short) 1),
                        new NewTopic(PaymentMessages.OUTCOME_TOPIC, 1, (short) 1))).all().get(30, TimeUnit.SECONDS);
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

    @Autowired PaymentProcessor processor;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;

    @BeforeEach
    void resetIsolatedDatabase() {
        jdbc.execute("TRUNCATE payment_outbox, payment_inbox, rejected_messages, payment_operations");
    }

    @Test
    void listsPersistedPaymentsAndCountsStatuses() throws Exception {
        var approved = command(UUID.randomUUID(), Scenario.APPROVE);
        process(approved);
        process(command(UUID.randomUUID(), Scenario.DECLINE));
        var response = get("/payments?page=0&size=1");
        assertThat(response.statusCode()).isEqualTo(200);
        var page = mapper.readTree(response.body());
        assertThat(page.path("items").size()).isEqualTo(1);
        assertThat(page.path("total").asLong()).isEqualTo(2);
        assertThat(get("/payments?page=1&size=1").statusCode()).isEqualTo(200);
        assertThat(get("/payments/summary").body()).contains("\"APPROVED\":1", "\"DECLINED\":1");
        assertThat(get("/payments/" + approved.orderId()).body()).contains("\"APPROVED\"");
        assertThat(get("/payments?size=0").statusCode()).isEqualTo(400);
    }

    private HttpResponse<String> get(String path) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void approvalDeclineAndTransientRetryAreDeterministic() {
        var approved = command(UUID.randomUUID(), Scenario.APPROVE);
        var declined = command(UUID.randomUUID(), Scenario.DECLINE);
        var transientFailure = command(UUID.randomUUID(), Scenario.TRANSIENT_ONCE);
        process(approved);
        process(declined);
        process(transientFailure);
        assertThat(processor.find(approved.orderId()).orElseThrow().status()).isEqualTo(Status.APPROVED);
        assertThat(processor.find(declined.orderId()).orElseThrow().status()).isEqualTo(Status.DECLINED);
        assertThat(processor.find(transientFailure.orderId()).orElseThrow().status()).isEqualTo(Status.RETRY_PENDING);
        jdbc.update("UPDATE payment_operations SET next_attempt_at = now() + interval '1 hour' WHERE order_id = ?",
                transientFailure.orderId());
        assertThat(processor.retryOne()).isFalse();
        jdbc.update("UPDATE payment_operations SET next_attempt_at = now() - interval '1 second' WHERE order_id = ?",
                transientFailure.orderId());
        assertThat(processor.retryOne()).isTrue();
        var result = processor.find(transientFailure.orderId()).orElseThrow();
        assertThat(result.status()).isEqualTo(Status.APPROVED);
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(processor.retryOne()).isFalse();
        assertThat(count("SELECT count(*) FROM payment_outbox")).isEqualTo(3);
    }

    @Test
    void concurrentDuplicatesCreateOneOperation() throws Exception {
        var command = command(UUID.randomUUID(), Scenario.APPROVE);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<CompletableFuture<Void>>();
            for (int i = 0; i < 16; i++) {
                var duplicate = i % 2 == 0 ? command : command(command.orderId(), Scenario.APPROVE);
                futures.add(CompletableFuture.runAsync(() -> process(duplicate), executor));
            }
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        }
        assertThat(count("SELECT count(*) FROM payment_operations")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM payment_outbox")).isEqualTo(1);
        var conflict = new Command(UUID.randomUUID(), "ProcessPayment", 1, Instant.now(), command.orderId(), null,
                command.orderId(), new Request(new BigDecimal("50.00"), "BRL", Scenario.APPROVE));
        process(conflict);
        assertThat(count("SELECT count(*) FROM rejected_messages")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM payment_operations")).isEqualTo(1);
    }

    @Test
    void rollsBackOperationAndInboxIfOutboxFails() {
        jdbc.execute("ALTER TABLE payment_outbox ADD CONSTRAINT test_reject_payment CHECK (false) NOT VALID");
        try {
            assertThatThrownBy(() -> process(command(UUID.randomUUID(), Scenario.APPROVE))).isInstanceOf(RuntimeException.class);
            assertThat(count("SELECT count(*) FROM payment_operations")).isZero();
            assertThat(count("SELECT count(*) FROM payment_inbox")).isZero();
        } finally {
            jdbc.execute("ALTER TABLE payment_outbox DROP CONSTRAINT test_reject_payment");
        }
    }

    @Test
    void kafkaCommandProducesOutcomeAndReconciliationResponse() throws Exception {
        var command = command(UUID.randomUUID(), Scenario.DECLINE);
        kafka.send(PaymentMessages.COMMAND_TOPIC, command.orderId().toString(), mapper.writeValueAsString(command))
                .get(15, TimeUnit.SECONDS);
        await(() -> processor.find(command.orderId()).isPresent());
        assertThat(new PaymentWorkers(processor, jdbc, kafka).publishOne()).isTrue();
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/payments/" + command.orderId()))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"status\":\"DECLINED\"", "\"attempts\":1");
        }
        var config = new HashMap<String, Object>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.KAFKA.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, UUID.randomUUID().toString());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            var partition = new TopicPartition(PaymentMessages.OUTCOME_TOPIC, 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            var outcomes = new ArrayList<Outcome>();
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (outcomes.isEmpty() && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(record -> outcomes.add(mapper.readValue(record.value(), Outcome.class)));
            }
            assertThat(outcomes).hasSize(1);
            assertThat(outcomes.getFirst().eventType()).isEqualTo("PaymentDeclined");
            assertThat(outcomes.getFirst().causationId()).isEqualTo(command.eventId());
        }
    }

    @Test
    void persistedOutcomeIsAvailableAfterRestart() {
        var command = command(UUID.randomUUID(), Scenario.APPROVE);
        process(command);
        var original = processor.find(command.orderId()).orElseThrow();
        try (var restarted = new SpringApplicationBuilder(PaymentApplication.class).web(WebApplicationType.NONE).run(
                "--spring.datasource.url=" + Infrastructure.POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + Infrastructure.POSTGRES.getUsername(),
                "--spring.datasource.password=" + Infrastructure.POSTGRES.getPassword(),
                "--payment.messaging.enabled=false", "--payment.workers.enabled=false")) {
            assertThat(restarted.getBean(PaymentProcessor.class).find(command.orderId())).contains(original);
        }
    }

    private Command command(UUID order, Scenario scenario) {
        return new Command(UUID.randomUUID(), "ProcessPayment", 1, Instant.now(), order, null, order,
                new Request(new BigDecimal("39.80"), "BRL", scenario));
    }

    private void process(Command command) {
        processor.process(command, new Source(PaymentMessages.COMMAND_TOPIC, 0, OFFSET.incrementAndGet()));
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
