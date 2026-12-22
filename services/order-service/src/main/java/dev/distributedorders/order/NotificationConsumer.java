package dev.distributedorders.order;

import dev.distributedorders.recovery.InvalidMessageException;
import dev.distributedorders.order.SagaMessages.Incoming;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "saga.messaging.enabled", havingValue = "true", matchIfMissing = true)
class NotificationConsumer {
    private final ObjectMapper mapper;
    private final NotificationDelivery delivery;
    private final MessageEvidence evidence;

    NotificationConsumer(ObjectMapper mapper, NotificationDelivery delivery, MessageEvidence evidence) {
        this.mapper = mapper;
        this.delivery = delivery;
        this.evidence = evidence;
    }

    @KafkaListener(topics = "orders.outcomes.v1", groupId = "order-notifications-v1")
    void receive(ConsumerRecord<String, String> record, Acknowledgment ack) {
        Incoming event;
        try {
            if (record.value() == null) throw new IllegalArgumentException();
            event = mapper.readValue(record.value(), Incoming.class);
            if (event == null || event.eventId() == null || event.orderId() == null || event.schemaVersion() != 1
                    || !event.orderId().toString().equals(record.key())
                    || !java.util.Set.of("OrderConfirmed", "OrderRejected", "OrderCancelled").contains(event.eventType())) {
                throw new IllegalArgumentException();
            }
        } catch (JacksonException | IllegalArgumentException | NullPointerException e) {
            evidence.reject(record, "Invalid notification message");
            throw new InvalidMessageException("Invalid notification message", e);
        }
        delivery.record(event);
        ack.acknowledge();
    }
}

@Service
class NotificationDelivery {
    private final JdbcTemplate jdbc;

    NotificationDelivery(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    void record(Incoming event) {
        // A durable simulated delivery replaces an external email call.
        jdbc.update("""
                INSERT INTO notification_deliveries (event_id, order_id, event_type) VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """, event.eventId(), event.orderId(), event.eventType());
    }
}
