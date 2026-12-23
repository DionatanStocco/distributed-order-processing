package dev.distributedorders.order;

import dev.distributedorders.order.OrderModels.CreateOrderRequest;
import dev.distributedorders.order.OrderModels.OrderResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OrderController {
    private final OrderService service;
    private final DemoScenarios demo;

    OrderController(OrderService service, DemoScenarios demo) {
        this.service = service;
        this.demo = demo;
    }

    @PostMapping("/orders")
    ResponseEntity<OrderResponse> create(@RequestHeader("Idempotency-Key") String key,
                                          @RequestHeader(value = "X-Demo-Payment-Scenario", required = false) String scenario,
                                          @Valid @RequestBody CreateOrderRequest request) {
        var order = service.create(key, request, demo.validate(scenario));
        return ResponseEntity.accepted().location(URI.create("/orders/" + order.id())).body(order);
    }

    @GetMapping("/orders/{id}")
    OrderResponse find(@PathVariable UUID id) {
        return service.find(id);
    }
}
