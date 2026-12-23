package dev.distributedorders.payment;

import dev.distributedorders.payment.PaymentMessages.Status;
import dev.distributedorders.payment.PaymentMessages.View;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class PaymentReadController {
    private final PaymentReads reads;

    PaymentReadController(PaymentReads reads) { this.reads = reads; }

    @GetMapping("/payments")
    PaymentReads.Page<View> list(@RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        return reads.list(page, size);
    }

    @GetMapping("/payments/summary")
    Map<String, Long> summary() { return reads.counts(); }
}

@Service
@Transactional(readOnly = true)
class PaymentReads {
    private final JdbcTemplate jdbc;

    PaymentReads(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Page<View> list(int page, int size) {
        if (page < 0 || page > 1_000_000 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        }
        var items = jdbc.query("""
                SELECT operation_id, order_id, amount, currency, status, attempts, updated_at
                FROM payment_operations ORDER BY updated_at DESC, operation_id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> new View(rs.getObject("operation_id", UUID.class), rs.getObject("order_id", UUID.class),
                rs.getBigDecimal("amount"), rs.getString("currency"), Status.valueOf(rs.getString("status")),
                rs.getInt("attempts"), rs.getTimestamp("updated_at").toInstant()), size, (long) page * size);
        return new Page<>(items, page, size, jdbc.queryForObject("SELECT count(*) FROM payment_operations", Long.class));
    }

    Map<String, Long> counts() {
        var counts = new LinkedHashMap<String, Long>();
        jdbc.query("SELECT status, count(*) AS amount FROM payment_operations GROUP BY status", rs -> {
            counts.put(rs.getString("status"), rs.getLong("amount"));
        });
        return counts;
    }

    record Page<T>(List<T> items, int page, int size, long total) {}
}
