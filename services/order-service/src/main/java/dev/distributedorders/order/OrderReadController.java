package dev.distributedorders.order;

import java.math.BigDecimal;
import java.time.Instant;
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
class OrderReadController {
    private final OrderReads reads;

    OrderReadController(OrderReads reads) { this.reads = reads; }

    @GetMapping("/orders")
    OrderReads.Page<OrderReads.Summary> list(@RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "20") int size) {
        return reads.list(page, size);
    }

    @GetMapping("/orders/summary")
    Map<String, Long> summary() { return reads.counts(); }
}

@Service
@Transactional(readOnly = true)
class OrderReads {
    private final JdbcTemplate jdbc;

    OrderReads(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Page<Summary> list(int page, int size) {
        if (page < 0 || page > 1_000_000 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        }
        var items = jdbc.query("""
                SELECT id, status, currency, total, created_at FROM orders
                ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> new Summary(rs.getObject("id", UUID.class), rs.getString("status"),
                rs.getString("currency"), rs.getBigDecimal("total"), rs.getTimestamp("created_at").toInstant()),
                size, (long) page * size);
        long total = jdbc.queryForObject("SELECT count(*) FROM orders", Long.class);
        return new Page<>(items, page, size, total);
    }

    Map<String, Long> counts() {
        var counts = new LinkedHashMap<String, Long>();
        jdbc.query("SELECT status, count(*) AS amount FROM orders GROUP BY status", rs -> {
            counts.put(rs.getString("status"), rs.getLong("amount"));
        });
        return counts;
    }

    record Summary(UUID id, String status, String currency, BigDecimal total, Instant createdAt) {}
    record Page<T>(List<T> items, int page, int size, long total) {}
}
