package dev.distributedorders.recovery;

import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

public final class RecoveryPolicy {
    private RecoveryPolicy() {}

    public static DefaultErrorHandler create(KafkaTemplate<String, String> kafka, MeterRegistry registry) {
        var handler = new DefaultErrorHandler((record, failure) -> {
            var message = new ProducerRecord<String, String>(record.topic() + ".dlt", record.partition(),
                    (String) record.key(), (String) record.value());
            var trace = record.headers().lastHeader("traceparent");
            if (trace != null) message.headers().add("traceparent", trace.value());
            header(message, "source-topic", record.topic());
            header(message, "source-partition", Integer.toString(record.partition()));
            header(message, "source-offset", Long.toString(record.offset()));
            header(message, "failure-type", failureType(failure));
            header(message, "failed-at", java.time.Instant.now().toString());
            try {
                kafka.send(message).get(12, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Dead letter publication interrupted", e);
            } catch (Exception e) {
                throw new IllegalStateException("Dead letter publication failed", e);
            }
        }, new FixedBackOff(1000L, 2));
        handler.addNotRetryableExceptions(InvalidMessageException.class);
        handler.setRetryListeners((record, failure, attempt) ->
                registry.counter("messaging.consumer.errors", "topic", record.topic()).increment());
        handler.setCommitRecovered(true);
        // A failed DLT send must leave the source offset uncommitted.
        handler.setResetStateOnRecoveryFailure(true);
        return handler;
    }

    private static void header(ProducerRecord<String, String> record, String key, String value) {
        record.headers().add(key, value.getBytes(StandardCharsets.UTF_8));
    }

    private static String failureType(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        return cause.getClass().getSimpleName();
    }
}
