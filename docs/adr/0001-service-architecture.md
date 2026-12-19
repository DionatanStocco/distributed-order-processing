# ADR 0001: Service ownership and asynchronous workflows

## Status

Accepted as the target architecture.

## Context

Order processing must tolerate duplicate messages and partial failures while preventing overselling and duplicate simulated payments.

## Decision

Use independently deployable services in a Maven monorepo. The order service will orchestrate a persisted saga. Inventory and payment services will own their data and exchange commands and outcomes through Kafka. Each service will use local transactions, with an outbox for reliable publication and an inbox for deduplication.

## Consequences

The design allows independent ownership and explicit recovery, with additional operational complexity and eventual consistency. The order service persists submitted events in its local transaction and publishes them through a polling relay. The inventory service records commands in an inbox and commits stock changes and outcomes in its own database. Delivery may be repeated, so consumers must be idempotent. Saga orchestration remains planned.
