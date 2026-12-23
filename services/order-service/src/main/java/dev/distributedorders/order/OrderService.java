package dev.distributedorders.order;

import dev.distributedorders.order.OrderModels.CreateOrderRequest;
import dev.distributedorders.order.OrderModels.OrderItem;
import dev.distributedorders.order.OrderModels.OrderResponse;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class OrderService {
    private final OrderRepository repository;
    private final OutboxRepository outbox;

    OrderService(OrderRepository repository, OutboxRepository outbox) {
        this.repository = repository;
        this.outbox = outbox;
    }

    @Transactional
    OrderResponse create(String key, CreateOrderRequest request) {
        return create(key, request, null);
    }

    @Transactional
    OrderResponse create(String key, CreateOrderRequest request, String scenario) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new OrderExceptions.InvalidOrder("Idempotency-Key must contain 1 to 128 letters, digits, dots, underscores, colons or hyphens.");
        }
        var skus = new HashSet<String>();
        for (var item : request.items()) {
            if (!skus.add(item.sku())) {
                throw new OrderExceptions.InvalidOrder("Each SKU must appear only once.");
            }
        }
        var hash = hash(request, scenario);
        var total = request.items().stream()
                .map(item -> item.unitPrice().multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var id = UUID.randomUUID();
        boolean created = repository.insert(id, key, hash, request, total, Instant.now());
        if (!created) {
            id = repository.findIdByKeyAndCheckHash(key, hash).orElseThrow();
        }
        var order = repository.findById(id).orElseThrow();
        if (created) {
            if (scenario != null) repository.setDemoScenario(id, scenario);
            outbox.enqueue(OrderSubmittedEvent.from(order));
        }
        return order;
    }

    @Transactional(readOnly = true)
    OrderResponse find(UUID id) {
        return repository.findById(id).orElseThrow(OrderExceptions.OrderNotFound::new);
    }

    private String hash(CreateOrderRequest request, String scenario) {
        var canonical = new StringBuilder(request.currency());
        if (scenario != null) canonical.append("|demo:").append(scenario);
        request.items().stream().sorted(Comparator.comparing(OrderItem::sku)).forEach(item ->
                canonical.append('|').append(item.sku()).append(':').append(item.quantity())
                        .append(':').append(item.unitPrice().setScale(2).toPlainString()));
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
