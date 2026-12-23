package dev.distributedorders.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@Import(HealthSummaryController.class)
public class OperationalMetrics {
    @Bean
    MetricsSampler metricsSampler(JdbcTemplate jdbc, MeterRegistry registry,
                                 @Value("${observability.outbox-table}") String table,
                                 @Value("${observability.orders:false}") boolean orders) {
        return new MetricsSampler(jdbc, registry, table, orders);
    }

    public static class MetricsSampler {
        private static final Logger log = LoggerFactory.getLogger(MetricsSampler.class);
        private final JdbcTemplate jdbc;
        private final String table;
        private final boolean orders;
        private volatile Snapshot snapshot = new Snapshot(Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                Double.NaN, Double.NaN, Double.NaN, Double.NaN);

        MetricsSampler(JdbcTemplate jdbc, MeterRegistry registry, String table, boolean orders) {
            if (!Set.of("event_outbox", "inventory_outbox", "payment_outbox").contains(table)) {
                throw new IllegalArgumentException("Unsupported outbox table");
            }
            this.jdbc = jdbc;
            this.table = table;
            this.orders = orders;
            Gauge.builder("outbox.pending", this, s -> s.snapshot.pending()).register(registry);
            Gauge.builder("outbox.oldest.age", this, s -> s.snapshot.lag()).baseUnit("seconds").register(registry);
            Gauge.builder("outbox.failed", this, s -> s.snapshot.failed()).register(registry);
            Gauge.builder("outbox.retry.retained", this, s -> s.snapshot.retries()).register(registry);
            Gauge.builder("observability.database.sample", this, s -> s.snapshot.up()).register(registry);
            if (orders) {
                Gauge.builder("orders.completed", this, s -> s.snapshot.confirmed()).tag("status", "confirmed").register(registry);
                Gauge.builder("orders.completed", this, s -> s.snapshot.cancelled()).tag("status", "cancelled").register(registry);
                Gauge.builder("orders.completed", this, s -> s.snapshot.rejected()).tag("status", "rejected").register(registry);
                Gauge.builder("orders.pending.age", this, s -> s.pendingAge()).baseUnit("seconds").register(registry);
            }
        }

        private volatile double age = Double.NaN;
        private double pendingAge() { return age; }

        @Scheduled(initialDelay = 1000, fixedDelay = 15000)
        public void sample() {
            try {
                var outbox = jdbc.queryForObject("""
                        SELECT count(*) FILTER (WHERE published_at IS NULL) AS pending,
                        coalesce(extract(epoch FROM now() - min(created_at) FILTER (WHERE published_at IS NULL)), 0) AS lag,
                        count(*) FILTER (WHERE failed_at IS NOT NULL AND published_at IS NULL) AS failed,
                        coalesce(sum(failure_count), 0) AS retries FROM %s
                        """.formatted(table), (rs, n) -> new double[] {rs.getDouble("pending"), rs.getDouble("lag"),
                        rs.getDouble("failed"), rs.getDouble("retries")});
                double confirmed = 0, cancelled = 0, rejected = 0;
                if (orders) {
                    var values = jdbc.queryForObject("""
                            SELECT count(*) FILTER (WHERE status = 'CONFIRMED') AS confirmed,
                            count(*) FILTER (WHERE status = 'CANCELLED') AS cancelled,
                            count(*) FILTER (WHERE status = 'REJECTED') AS rejected,
                            coalesce(extract(epoch FROM now() - min(created_at) FILTER
                              (WHERE status NOT IN ('CONFIRMED','CANCELLED','REJECTED'))), 0) AS age FROM orders
                            """, (rs, n) -> new double[] {rs.getDouble("confirmed"), rs.getDouble("cancelled"),
                            rs.getDouble("rejected"), rs.getDouble("age")});
                    confirmed = values[0]; cancelled = values[1]; rejected = values[2]; age = values[3];
                }
                snapshot = new Snapshot(outbox[0], outbox[1], outbox[2], outbox[3], 1, confirmed, cancelled, rejected);
            } catch (RuntimeException e) {
                age = Double.NaN;
                snapshot = new Snapshot(Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0,
                        Double.NaN, Double.NaN, Double.NaN);
                log.warn("Operational metric sampling failed: {}", e.getClass().getSimpleName());
            }
        }
    }

    record Snapshot(double pending, double lag, double failed, double retries, double up,
                    double confirmed, double cancelled, double rejected) {}
}
