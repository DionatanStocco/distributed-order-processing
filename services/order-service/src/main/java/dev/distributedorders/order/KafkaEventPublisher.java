package dev.distributedorders.order;

import dev.distributedorders.observability.TraceHeaders;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
class KafkaEventPublisher implements EventPublisher {
    private final KafkaTemplate<String, String> kafka;

    KafkaEventPublisher(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public void publish(OutboxRepository.Claim claim) {
        try {
            kafka.send(TraceHeaders.record(claim.topic(), claim.orderId().toString(), claim.payload(), claim.traceparent()))
                    .get(12, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Kafka publication interrupted", e);
        } catch (Exception e) {
            throw new IllegalStateException("Kafka publication failed", e);
        }
    }
}
