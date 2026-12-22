package dev.distributedorders.payment;

import dev.distributedorders.recovery.InvalidMessageException;
import dev.distributedorders.payment.PaymentMessages.Command;
import dev.distributedorders.payment.PaymentMessages.Source;
import java.math.RoundingMode;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "payment.messaging.enabled", havingValue = "true", matchIfMissing = true)
class PaymentListener {
    private final ObjectMapper mapper;
    private final PaymentProcessor processor;

    PaymentListener(ObjectMapper mapper, PaymentProcessor processor) {
        this.mapper = mapper;
        this.processor = processor;
    }

    @KafkaListener(topics = PaymentMessages.COMMAND_TOPIC)
    void receive(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        var source = new Source(record.topic(), record.partition(), record.offset());
        Command command;
        try {
            if (record.value() == null) {
                throw new IllegalArgumentException("Empty command");
            }
            command = mapper.readValue(record.value(), Command.class);
            validate(command, record.key());
        } catch (JacksonException | IllegalArgumentException | ArithmeticException e) {
            processor.quarantine(source, "Invalid payment command");
            throw new InvalidMessageException("Invalid payment command", e);
        }
        processor.process(command, source);
        acknowledgment.acknowledge();
    }

    private void validate(Command command, String key) {
        if (command == null || command.eventId() == null || command.orderId() == null
                || command.correlationId() == null || command.occurredAt() == null || command.schemaVersion() != 1
                || !"ProcessPayment".equals(command.eventType()) || !command.orderId().toString().equals(key)
                || command.payload() == null || command.payload().amount() == null
                || command.payload().scenario() == null || command.payload().currency() == null
                || !Set.of("BRL", "USD", "EUR").contains(command.payload().currency())) {
            throw new IllegalArgumentException("Invalid payment command");
        }
        if (command.payload().amount().scale() < -22 || command.payload().amount().scale() > 2
                || command.payload().amount().precision() > 24) {
            throw new IllegalArgumentException("Invalid amount precision");
        }
        var amount = command.payload().amount().setScale(2, RoundingMode.UNNECESSARY);
        if (amount.signum() <= 0 || amount.precision() > 24) {
            throw new IllegalArgumentException("Invalid amount");
        }
    }
}
