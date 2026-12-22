package dev.distributedorders.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OrderModels {
    private OrderModels() {}

    public record CreateOrderRequest(
            @NotBlank @Pattern(regexp = "BRL|USD|EUR") String currency,
            @NotEmpty @Size(max = 100) List<@NotNull @Valid OrderItem> items) {}

    public record OrderItem(
            @NotBlank @Pattern(regexp = "[A-Z0-9_-]{1,64}") String sku,
            @Min(1) @Max(1000) int quantity,
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal unitPrice) {}

    public enum OrderStatus { PENDING, INVENTORY_RESERVED, PAYMENT_PENDING, CONFIRMED, REJECTED, COMPENSATING, CANCELLED }

    public record OrderResponse(
            UUID id, OrderStatus status, String currency, BigDecimal total,
            List<OrderItem> items, Instant createdAt) {}
}
