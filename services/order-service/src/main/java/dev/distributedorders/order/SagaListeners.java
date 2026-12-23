package dev.distributedorders.order;

import dev.distributedorders.recovery.InvalidMessageException;
import dev.distributedorders.recovery.RecoveryPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import dev.distributedorders.order.SagaMessages.Incoming;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Configuration
class SagaKafkaConfiguration {
    @Bean
    DefaultErrorHandler sagaErrorHandler(KafkaTemplate<String, String> kafka, MeterRegistry registry) {
        return RecoveryPolicy.create(kafka, registry);
    }
}

@Component
@ConditionalOnProperty(name = "saga.messaging.enabled", havingValue = "true", matchIfMissing = true)
class SagaListener {
    private static final Logger log = LoggerFactory.getLogger(SagaListener.class);
    private final ObjectMapper mapper;
    private final SagaOrchestrator saga;
    private final MessageEvidence evidence;

    SagaListener(ObjectMapper mapper, SagaOrchestrator saga, MessageEvidence evidence) {
        this.mapper = mapper;
        this.saga = saga;
        this.evidence = evidence;
    }

    @KafkaListener(topics = {"orders.submitted.v1", "inventory.outcomes.v1", "payment.outcomes.v1"},
            groupId = "order-saga-v1")
    void receive(ConsumerRecord<String, String> record, Acknowledgment ack) {
        Incoming event;
        try {
            if (record.value() == null) throw new IllegalArgumentException();
            event = mapper.readValue(record.value(), Incoming.class);
            if (event == null || event.eventId() == null || event.orderId() == null
                    || event.correlationId() == null || event.occurredAt() == null || event.schemaVersion() != 1
                    || !event.orderId().toString().equals(record.key()) || !allowed(record.topic(), event.eventType())) {
                throw new IllegalArgumentException();
            }
        } catch (JacksonException | IllegalArgumentException e) {
            evidence.reject(record, "Invalid saga message");
            throw new InvalidMessageException("Invalid saga message", e);
        }
        saga.accept(event, fingerprint(record.value()));
        ack.acknowledge();
    }

    private boolean allowed(String topic, String type) {
        if (type == null) return false;
        return switch (topic) {
            case "orders.submitted.v1" -> type.equals("OrderSubmitted");
            case "inventory.outcomes.v1" -> type.equals("InventoryReserved") || type.equals("InventoryRejected")
                    || type.equals("InventoryReleased");
            case "payment.outcomes.v1" -> type.equals("PaymentApproved") || type.equals("PaymentDeclined");
            default -> false;
        };
    }

    static String fingerprint(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

@Component
class MessageEvidence {
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    MessageEvidence(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void reject(ConsumerRecord<String, String> record, String reason) {
        jdbc.update("""
                INSERT INTO saga_rejections (topic, partition_id, record_offset, reason) VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, record.topic(), record.partition(), record.offset(), reason);
    }
}
