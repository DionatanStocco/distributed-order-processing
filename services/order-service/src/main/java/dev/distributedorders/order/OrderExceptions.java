package dev.distributedorders.order;

final class OrderExceptions {
    private OrderExceptions() {}

    static class InvalidOrder extends RuntimeException {
        InvalidOrder(String message) { super(message); }
    }

    static class IdempotencyConflict extends RuntimeException {}
    static class OrderNotFound extends RuntimeException {}
}
