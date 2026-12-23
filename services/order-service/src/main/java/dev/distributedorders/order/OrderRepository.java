package dev.distributedorders.order;

import dev.distributedorders.order.OrderModels.CreateOrderRequest;
import dev.distributedorders.order.OrderModels.OrderItem;
import dev.distributedorders.order.OrderModels.OrderResponse;
import dev.distributedorders.order.OrderModels.OrderStatus;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class OrderRepository {
    private final JdbcTemplate jdbc;

    OrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void setDemoScenario(UUID id, String scenario) {
        jdbc.update("UPDATE orders SET demo_payment_scenario = ? WHERE id = ?", scenario, id);
    }

    boolean insert(UUID id, String key, String hash, CreateOrderRequest request, BigDecimal total, Instant now) {
        int inserted = jdbc.update("""
                INSERT INTO orders (id, idempotency_key, request_hash, status, currency, total, created_at)
                VALUES (?, ?, ?, 'PENDING', ?, ?, ?)
                ON CONFLICT (idempotency_key) DO NOTHING
                """, id, key, hash, request.currency(), total, Timestamp.from(now));
        if (inserted == 0) {
            return false;
        }
        for (OrderItem item : request.items()) {
            jdbc.update("""
                    INSERT INTO order_items (order_id, sku, quantity, unit_price) VALUES (?, ?, ?, ?)
                    """, id, item.sku(), item.quantity(), item.unitPrice());
        }
        return true;
    }

    Optional<UUID> findIdByKeyAndCheckHash(String key, String hash) {
        var rows = jdbc.query("SELECT id, request_hash FROM orders WHERE idempotency_key = ?",
                (rs, row) -> new KeyRecord(rs.getObject("id", UUID.class), rs.getString("request_hash")), key);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        if (!rows.getFirst().hash().equals(hash)) {
            throw new OrderExceptions.IdempotencyConflict();
        }
        return Optional.of(rows.getFirst().id());
    }

    Optional<OrderResponse> findById(UUID id) {
        var rows = jdbc.query("SELECT id, status, currency, total, created_at FROM orders WHERE id = ?",
                (rs, row) -> new OrderRow(rs.getObject("id", UUID.class),
                        OrderStatus.valueOf(rs.getString("status")), rs.getString("currency"),
                        rs.getBigDecimal("total"), rs.getTimestamp("created_at").toInstant()), id);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        var items = jdbc.query("SELECT sku, quantity, unit_price FROM order_items WHERE order_id = ? ORDER BY sku",
                (rs, row) -> new OrderItem(rs.getString("sku"), rs.getInt("quantity"), rs.getBigDecimal("unit_price")), id);
        var order = rows.getFirst();
        return Optional.of(new OrderResponse(order.id(), order.status(), order.currency(), order.total(), items, order.createdAt()));
    }

    private record KeyRecord(UUID id, String hash) {}
    private record OrderRow(UUID id, OrderStatus status, String currency, BigDecimal total, Instant createdAt) {}
}
