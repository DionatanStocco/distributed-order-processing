package dev.distributedorders.inventory;

import java.time.Instant;
import java.util.List;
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
class InventoryReadController {
    private final InventoryReads reads;

    InventoryReadController(InventoryReads reads) { this.reads = reads; }

    @GetMapping("/inventory/stock")
    InventoryReads.Page<InventoryReads.Stock> stock(@RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return reads.stock(page, size);
    }

    @GetMapping("/inventory/reservations")
    InventoryReads.Page<InventoryReads.Reservation> reservations(@RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "20") int size) {
        return reads.reservations(page, size);
    }

    @GetMapping("/inventory/summary")
    InventoryReads.Summary summary() { return reads.summary(); }
}

@Service
@Transactional(readOnly = true)
class InventoryReads {
    private final JdbcTemplate jdbc;

    InventoryReads(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private long offset(int page, int size) {
        if (page < 0 || page > 1_000_000 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        }
        return (long) page * size;
    }

    Page<Stock> stock(int page, int size) {
        var items = jdbc.query("SELECT sku, available FROM stock ORDER BY sku LIMIT ? OFFSET ?",
                (rs, row) -> new Stock(rs.getString("sku"), rs.getInt("available")), size, offset(page, size));
        return new Page<>(items, page, size, jdbc.queryForObject("SELECT count(*) FROM stock", Long.class));
    }

    Page<Reservation> reservations(int page, int size) {
        var items = jdbc.query("""
                SELECT order_id, status, updated_at FROM reservations
                ORDER BY updated_at DESC, order_id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> new Reservation(rs.getObject("order_id", UUID.class), rs.getString("status"),
                rs.getTimestamp("updated_at").toInstant()), size, offset(page, size));
        return new Page<>(items, page, size, jdbc.queryForObject("SELECT count(*) FROM reservations", Long.class));
    }

    Summary summary() {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM stock) AS skus,
                       (SELECT coalesce(sum(available), 0) FROM stock) AS units,
                       (SELECT count(*) FROM reservations) AS reservations
                """, (rs, row) -> new Summary(rs.getLong("skus"), rs.getLong("units"), rs.getLong("reservations")));
    }

    record Stock(String sku, int available) {}
    record Reservation(UUID orderId, String status, Instant updatedAt) {}
    record Summary(long skuCount, long availableUnits, long reservationCount) {}
    record Page<T>(List<T> items, int page, int size, long total) {}
}
