package dev.distributedorders.order;

import dev.distributedorders.order.SagaMessages.Incoming;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
@ConditionalOnProperty(name = "recovery.replay.enabled", havingValue = "true")
class RecoveryController {
    private static final Set<String> TOPICS = Set.of("orders.submitted.v1", "inventory.commands.v1",
            "inventory.outcomes.v1", "payment.commands.v1", "payment.outcomes.v1", "orders.outcomes.v1");
    private static final Map<String, Set<String>> TYPES = Map.of(
            "orders.submitted.v1", Set.of("OrderSubmitted"),
            "inventory.commands.v1", Set.of("ReserveInventory", "ReleaseInventory"),
            "inventory.outcomes.v1", Set.of("InventoryReserved", "InventoryRejected", "InventoryReleased"),
            "payment.commands.v1", Set.of("ProcessPayment"),
            "payment.outcomes.v1", Set.of("PaymentApproved", "PaymentDeclined"),
            "orders.outcomes.v1", Set.of("OrderConfirmed", "OrderRejected", "OrderCancelled"));
    private final String bootstrap;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;
    private final ReplayAudit audit;

    RecoveryController(@Value("${spring.kafka.bootstrap-servers}") String bootstrap,
                       KafkaTemplate<String, String> kafka, ObjectMapper mapper, ReplayAudit audit) {
        this.bootstrap = bootstrap;
        this.kafka = kafka;
        this.mapper = mapper;
        this.audit = audit;
    }

    record Request(@NotBlank String topic, @Min(0) @Max(2) int partition, @Min(0) long offset,
                   @NotBlank @Size(max = 100) String operator, @NotBlank @Size(max = 300) String reason,
                   boolean execute) {}
    record Result(UUID eventId, String eventType, UUID replayId, String status) {}

    @PostMapping("/internal/recovery/replays")
    Result replay(@Valid @RequestBody Request request) {
        if (!TOPICS.contains(request.topic())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown topic");
        String value = null;
        String key = null;
        byte[] traceparent = null;
        var partition = new TopicPartition(request.topic() + ".dlt", request.partition());
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 10000))) {
            consumer.assign(Set.of(partition));
            consumer.seek(partition, request.offset());
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline && value == null) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.offset() != request.offset()) {
                        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Offset not found");
                    }
                    key = record.key();
                    value = record.value();
                    var trace = record.headers().lastHeader("traceparent");
                    if (trace != null) traceparent = trace.value();
                    break;
                }
            }
        }
        if (value == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record unavailable");
        Incoming event;
        try {
            event = mapper.readValue(value, Incoming.class);
            if (event == null || event.eventId() == null || event.orderId() == null || event.schemaVersion() != 1
                    || event.occurredAt() == null || event.correlationId() == null
                    || !event.orderId().equals(event.correlationId()) || event.eventType() == null
                    || !TYPES.get(request.topic()).contains(event.eventType()) || !event.orderId().toString().equals(key)) {
                throw new IllegalArgumentException();
            }
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid envelope requires manual correction");
        }
        if (!request.execute()) return new Result(event.eventId(), event.eventType(), null, "PREVIEW");
        UUID replayId = audit.prepare(request.topic(), request.partition(), request.offset(), event.eventId(),
                request.operator(), request.reason());
        try {
            var record = new ProducerRecord<String, String>(request.topic(), request.partition(), key, value);
            if (traceparent != null) record.headers().add("traceparent", traceparent);
            kafka.send(record).get(12, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            audit.uncertain(replayId);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Replay outcome uncertain");
        } catch (Exception e) {
            audit.uncertain(replayId);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Replay outcome uncertain");
        }
        audit.sent(replayId);
        return new Result(event.eventId(), event.eventType(), replayId, "SENT");
    }
}

@Service
class ReplayAudit {
    private final JdbcTemplate jdbc;

    ReplayAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    UUID prepare(String topic, int partition, long offset, UUID eventId, String operator, String reason) {
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO recovery_replay_audit
                  (replay_id, source_topic, dlt_partition, dlt_offset, event_id, operator_name, reason, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PREPARED') ON CONFLICT DO NOTHING
                """, id, topic, partition, offset, eventId, operator, reason);
        if (inserted == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Replay already attempted");
        return id;
    }

    @Transactional
    void sent(UUID id) {
        jdbc.update("UPDATE recovery_replay_audit SET status = 'SENT', updated_at = now() WHERE replay_id = ?", id);
    }

    @Transactional
    void uncertain(UUID id) {
        jdbc.update("UPDATE recovery_replay_audit SET status = 'UNCERTAIN', updated_at = now() WHERE replay_id = ?", id);
    }
}
