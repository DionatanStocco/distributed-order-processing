package dev.distributedorders.observability;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.MDC;

public final class TraceHeaders {
    private TraceHeaders() {}

    public static String current() {
        String trace = MDC.get("traceId");
        String span = MDC.get("spanId");
        if (trace == null || span == null || !trace.matches("[0-9a-f]{32}") || !span.matches("[0-9a-f]{16}")) return null;
        return "00-" + trace + "-" + span + ("false".equalsIgnoreCase(MDC.get("sampled")) ? "-00" : "-01");
    }

    public static ProducerRecord<String, String> record(String topic, String key, String value, String traceparent) {
        var record = new ProducerRecord<String, String>(topic, key, value);
        if (traceparent != null && traceparent.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]")) {
            record.headers().add("traceparent", traceparent.getBytes(StandardCharsets.US_ASCII));
        }
        return record;
    }
}
