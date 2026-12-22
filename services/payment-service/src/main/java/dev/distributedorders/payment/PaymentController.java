package dev.distributedorders.payment;

import dev.distributedorders.payment.PaymentMessages.View;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PaymentController {
    private final PaymentProcessor processor;

    PaymentController(PaymentProcessor processor) {
        this.processor = processor;
    }

    @GetMapping("/payments/{orderId}")
    ResponseEntity<View> find(@PathVariable UUID orderId) {
        return ResponseEntity.of(processor.find(orderId));
    }
}
