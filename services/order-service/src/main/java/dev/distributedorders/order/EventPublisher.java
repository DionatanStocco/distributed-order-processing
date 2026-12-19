package dev.distributedorders.order;

interface EventPublisher {
    void publish(OutboxRepository.Claim claim);
}
