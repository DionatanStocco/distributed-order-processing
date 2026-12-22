package dev.distributedorders.inventory;

import dev.distributedorders.recovery.InvalidMessageException;
import dev.distributedorders.inventory.InventoryMessages.Command;
import dev.distributedorders.inventory.InventoryMessages.Source;
import java.util.HashSet;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "inventory.messaging.enabled", havingValue = "true", matchIfMissing = true)
class InventoryListener {
    private final ObjectMapper mapper;
    private final InventoryProcessor processor;

    InventoryListener(ObjectMapper mapper, InventoryProcessor processor) {
        this.mapper = mapper;
        this.processor = processor;
    }

    @KafkaListener(topics = InventoryMessages.COMMAND_TOPIC)
    void receive(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        var source = new Source(record.topic(), record.partition(), record.offset());
        Command command;
        try {
            if (record.value() == null) {
                throw new IllegalArgumentException("Empty command");
            }
            command = mapper.readValue(record.value(), Command.class);
            validate(command, record.key());
        } catch (JacksonException | IllegalArgumentException e) {
            processor.quarantine(source, "Invalid command envelope or payload");
            throw new InvalidMessageException("Invalid inventory command", e);
        }
        processor.process(command, source);
        acknowledgment.acknowledge();
    }

    private void validate(Command command, String key) {
        if (command == null || command.eventId() == null || command.orderId() == null
                || command.correlationId() == null || command.occurredAt() == null
                || command.schemaVersion() != 1 || !command.orderId().toString().equals(key)) {
            throw new IllegalArgumentException("Invalid envelope");
        }
        if ("ReleaseInventory".equals(command.eventType())) {
            if (command.payload() == null || (command.payload().items() != null && !command.payload().items().isEmpty())) {
                throw new IllegalArgumentException("Release must not specify items");
            }
            return;
        }
        if (!"ReserveInventory".equals(command.eventType()) || command.payload() == null
                || command.payload().items() == null || command.payload().items().isEmpty()
                || command.payload().items().size() > 100) {
            throw new IllegalArgumentException("Invalid reservation");
        }
        var skus = new HashSet<String>();
        for (var item : command.payload().items()) {
            if (item == null || item.sku() == null || !item.sku().matches("[A-Z0-9_-]{1,64}")
                    || item.quantity() < 1 || item.quantity() > 1000 || !skus.add(item.sku())) {
                throw new IllegalArgumentException("Invalid item");
            }
        }
    }
}
