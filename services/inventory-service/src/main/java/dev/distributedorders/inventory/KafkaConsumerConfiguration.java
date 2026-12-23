package dev.distributedorders.inventory;

import dev.distributedorders.recovery.RecoveryPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;

@Configuration
class KafkaConsumerConfiguration {
    @Bean
    DefaultErrorHandler inventoryErrorHandler(KafkaTemplate<String, String> kafka, MeterRegistry registry) {
        return RecoveryPolicy.create(kafka, registry);
    }
}
