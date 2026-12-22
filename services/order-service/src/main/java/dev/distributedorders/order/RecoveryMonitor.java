package dev.distributedorders.order;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "recovery.monitor.enabled", havingValue = "true", matchIfMissing = true)
class RecoveryMonitor {
    private final JdbcTemplate jdbc;

    RecoveryMonitor(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    @Transactional
    void inspect() {
        // Serialize scans across replicas without holding locks during network calls.
        boolean acquired = Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(704107)", Boolean.class));
        if (!acquired) return;
        jdbc.update("UPDATE recovery_incidents SET resolved_at = now() WHERE resolved_at IS NULL");
        jdbc.update("""
                INSERT INTO recovery_incidents (order_id, kind)
                SELECT order_id, kind FROM (
                    SELECT DISTINCT order_id, 'OUTBOX_FAILED' AS kind FROM event_outbox WHERE failed_at IS NOT NULL
                    UNION
                    SELECT s.order_id, 'COMPENSATION_STALLED' FROM order_sagas s JOIN orders o ON o.id = s.order_id
                    WHERE o.status = 'COMPENSATING' AND s.updated_at < now() - interval '30 seconds'
                    UNION
                    SELECT s.order_id, 'PAYMENT_UNRESOLVED' FROM order_sagas s JOIN orders o ON o.id = s.order_id
                    WHERE o.status = 'PAYMENT_PENDING' AND s.updated_at < now() - interval '2 minutes'
                ) observed
                ON CONFLICT (order_id, kind) DO UPDATE SET last_seen_at = now(), resolved_at = NULL
                """);
    }
}
