package dev.distributedorders.payment;

import dev.distributedorders.recovery.RecoveryPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;

@Configuration
class KafkaConsumerConfiguration {
    @Bean
    DefaultErrorHandler paymentErrorHandler(KafkaTemplate<String, String> kafka) {
        return RecoveryPolicy.create(kafka);
    }
}
