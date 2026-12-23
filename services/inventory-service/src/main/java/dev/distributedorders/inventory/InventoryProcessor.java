package dev.distributedorders.inventory;

import dev.distributedorders.observability.TraceHeaders;
import dev.distributedorders.inventory.InventoryMessages.Command;
import dev.distributedorders.inventory.InventoryMessages.Item;
import dev.distributedorders.inventory.InventoryMessages.Outcome;
import dev.distributedorders.inventory.InventoryMessages.OutcomePayload;
import dev.distributedorders.inventory.InventoryMessages.Source;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class InventoryProcessor {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    InventoryProcessor(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional
    void process(Command command, Source source) {
        var items = command.payload() == null || command.payload().items() == null
                ? List.<Item>of() : command.payload().items().stream().sorted(Comparator.comparing(Item::sku)).toList();
        var itemHash = hash(items.toString());
        var commandHash = hash(command.eventType() + "|" + command.orderId() + "|" + command.correlationId()
                + "|" + command.causationId() + "|" + command.occurredAt() + "|" + itemHash);
        int inserted = jdbc.update("""
                INSERT INTO inventory_inbox (event_id, order_id, command_hash) VALUES (?, ?, ?)
                ON CONFLICT (event_id) DO NOTHING
                """, command.eventId(), command.orderId(), commandHash);
        if (inserted == 0) {
            var previous = jdbc.queryForObject("SELECT command_hash FROM inventory_inbox WHERE event_id = ?",
                    String.class, command.eventId());
            if (!commandHash.equals(previous)) {
                quarantine(source, "Event ID reused with different command");
            }
            return;
        }
        jdbc.update("INSERT INTO reservations (order_id, status) VALUES (?, 'NEW') ON CONFLICT DO NOTHING", command.orderId());
        var reservation = jdbc.queryForObject("SELECT status, request_hash FROM reservations WHERE order_id = ? FOR UPDATE",
                (rs, row) -> new Reservation(rs.getString("status"), rs.getString("request_hash")), command.orderId());
        if ("ReserveInventory".equals(command.eventType())) {
            reserve(command, source, items, itemHash, reservation);
        } else {
            release(command, reservation);
        }
    }

    private void reserve(Command command, Source source, List<Item> items, String hash, Reservation reservation) {
        if (!"NEW".equals(reservation.status())) {
            if ("RELEASED".equals(reservation.status()) || !hash.equals(reservation.hash())) {
                quarantine(source, "Reservation is released or request differs");
            }
            return;
        }
        boolean available = true;
        // Lock SKUs in a consistent order before changing any stock.
        for (var item : items) {
            var quantities = jdbc.query("SELECT available FROM stock WHERE sku = ? FOR UPDATE",
                    (rs, row) -> rs.getInt(1), item.sku());
            if (quantities.isEmpty() || quantities.getFirst() < item.quantity()) {
                available = false;
            }
        }
        if (!available) {
            updateReservation(command.orderId(), "REJECTED", hash);
            emit(command, "InventoryRejected", items, "INSUFFICIENT_STOCK");
            return;
        }
        for (var item : items) {
            int changed = jdbc.update("UPDATE stock SET available = available - ? WHERE sku = ? AND available >= ?",
                    item.quantity(), item.sku(), item.quantity());
            if (changed != 1) {
                throw new IllegalStateException("Stock changed while locked");
            }
            jdbc.update("INSERT INTO reservation_items (order_id, sku, quantity) VALUES (?, ?, ?)",
                    command.orderId(), item.sku(), item.quantity());
        }
        updateReservation(command.orderId(), "RESERVED", hash);
        emit(command, "InventoryReserved", items, null);
    }

    private void release(Command command, Reservation reservation) {
        if ("RELEASED".equals(reservation.status())) {
            return;
        }
        var items = jdbc.query("SELECT sku, quantity FROM reservation_items WHERE order_id = ? ORDER BY sku",
                (rs, row) -> new Item(rs.getString("sku"), rs.getInt("quantity")), command.orderId());
        if ("RESERVED".equals(reservation.status())) {
            for (var item : items) {
                jdbc.update("UPDATE stock SET available = available + ? WHERE sku = ?", item.quantity(), item.sku());
            }
        }
        updateReservation(command.orderId(), "RELEASED", reservation.hash());
        emit(command, "InventoryReleased", items, null);
    }

    private void updateReservation(UUID orderId, String status, String hash) {
        jdbc.update("UPDATE reservations SET status = ?, request_hash = ?, updated_at = now() WHERE order_id = ?",
                status, hash, orderId);
    }

    private void emit(Command command, String type, List<Item> items, String reason) {
        var outcome = new Outcome(UUID.randomUUID(), type, 1, Instant.now(), command.correlationId(),
                command.eventId(), command.orderId(), new OutcomePayload(items, reason));
        jdbc.update("INSERT INTO inventory_outbox (event_id, order_id, event_type, payload, traceparent) VALUES (?, ?, ?, ?, ?)",
                outcome.eventId(), outcome.orderId(), outcome.eventType(), mapper.writeValueAsString(outcome), TraceHeaders.current());
    }

    @Transactional
    public void quarantine(Source source, String reason) {
        jdbc.update("""
                INSERT INTO rejected_messages (topic, partition_id, record_offset, reason) VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, source.topic(), source.partition(), source.offset(), reason);
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private record Reservation(String status, String hash) {}
}
