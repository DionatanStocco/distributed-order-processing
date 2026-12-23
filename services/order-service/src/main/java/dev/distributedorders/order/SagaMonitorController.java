package dev.distributedorders.order;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class SagaMonitorController {
    private final SagaHistory history;
    private final Semaphore slots = new Semaphore(64);
    private final java.util.concurrent.ExecutorService streams = Executors.newVirtualThreadPerTaskExecutor();

    SagaMonitorController(SagaHistory history) { this.history = history; }

    @GetMapping("/orders/{id}/saga")
    SagaHistory.Snapshot snapshot(@PathVariable UUID id) { return history.snapshot(id); }

    @GetMapping(value = "/orders/{id}/saga/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@PathVariable UUID id) {
        var initial = history.snapshot(id);
        if (!slots.tryAcquire()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Stream limit reached");
        var emitter = new SseEmitter(60_000L);
        var active = new AtomicBoolean(true);
        emitter.onCompletion(() -> active.set(false));
        emitter.onTimeout(() -> active.set(false));
        emitter.onError(error -> active.set(false));
        try {
            streams.submit(() -> publish(id, initial, emitter, active));
        } catch (RuntimeException e) {
            slots.release();
            throw e;
        }
        return emitter;
    }

    private void publish(UUID id, SagaHistory.Snapshot initial, SseEmitter emitter, AtomicBoolean active) {
        try {
            // A complete snapshot on every connection also covers missed events after reconnect.
            emitter.send(SseEmitter.event().name("snapshot").id(initial.lastSequence()).data(initial));
            String last = initial.lastSequence();
            var current = initial;
            for (int tick = 0; active.get() && !current.terminal() && tick < 25; tick++) {
                Thread.sleep(2_000);
                if (!active.get()) break;
                current = history.snapshot(id);
                for (var transition : current.transitions()) {
                    if (Long.parseLong(transition.sequence()) > Long.parseLong(last)) {
                        emitter.send(SseEmitter.event().name("transition").id(transition.sequence()).data(transition));
                        last = transition.sequence();
                    }
                }
                if (tick % 2 == 0) emitter.send(SseEmitter.event().comment("keepalive"));
            }
            if (active.get()) emitter.complete();
        } catch (IOException | RuntimeException e) {
            emitter.completeWithError(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            emitter.complete();
        } finally {
            slots.release();
        }
    }

    @PreDestroy
    void shutdown() { streams.shutdownNow(); }
}

@Service
@Transactional(readOnly = true)
class SagaHistory {
    private final JdbcTemplate jdbc;
    SagaHistory(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Snapshot snapshot(UUID id) {
        // One statement gives the status and transitions from the same database snapshot.
        var rows = jdbc.query("""
                SELECT o.status, o.created_at, t.sequence_id, t.from_status, t.to_status, t.occurred_at
                FROM orders o LEFT JOIN saga_transitions t ON t.order_id = o.id
                WHERE o.id = ? ORDER BY t.sequence_id
                """, (rs, row) -> new Row(rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
                rs.getObject("sequence_id", Long.class), rs.getString("from_status"), rs.getString("to_status"),
                rs.getTimestamp("occurred_at") == null ? null : rs.getTimestamp("occurred_at").toInstant()), id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        var transitions = new ArrayList<Transition>();
        for (var row : rows) {
            if (row.sequence() != null) transitions.add(new Transition(row.sequence().toString(), row.from(),
                    row.to(), row.occurredAt()));
        }
        return new Snapshot(id, rows.getFirst().status(), rows.getFirst().createdAt(), List.copyOf(transitions));
    }

    private record Row(String status, Instant createdAt, Long sequence, String from, String to, Instant occurredAt) {}
    record Transition(String sequence, String from, String to, Instant occurredAt) {}
    record Snapshot(UUID orderId, String status, Instant createdAt, List<Transition> transitions) {
        String lastSequence() { return transitions.isEmpty() ? "0" : transitions.getLast().sequence(); }
        boolean terminal() { return List.of("CONFIRMED", "REJECTED", "CANCELLED").contains(status); }
    }
}
