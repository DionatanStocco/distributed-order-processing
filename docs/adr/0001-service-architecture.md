# ADR 0001: Service ownership and asynchronous workflows

## Status

Accepted as the target architecture.

## Context

Order processing must tolerate duplicate messages and partial failures while preventing overselling and duplicate simulated payments.

## Decision

Use independently deployable services in a Maven monorepo. The order service orchestrates a persisted saga. Inventory and payment services own their data and exchange commands and outcomes through Kafka. Each service uses local transactions, with an outbox for reliable publication and an inbox for deduplication. A notification consumer runs in the order service deployment with its own consumer group and durable simulated delivery records.

## Consequences

The design allows independent ownership and explicit recovery, with additional operational complexity and eventual consistency. The order service persists transitions and commands in one local transaction. Inventory and payment record commands in their own inboxes and commit business changes and outcomes in their own databases. Payment persists one simulated operation per order and exposes its current state for reconciliation. Delivery may be repeated, so consumers must be idempotent. See [Saga operations](../saga.md) for timeout and compensation behavior.

Consumers retry transient failures twice before publishing the original record to its source topic's `.dlt` topic. Invalid envelopes go directly to the dead-letter topic after recording evidence. Recovery requires an acknowledged DLT publication before the source offset is committed. Operators can preview and audit replay as described in the [Recovery runbook](../failure-recovery.md).

Operational metrics are sampled from each service's own database and scraped by Prometheus. Grafana is provisioned with a dashboard and Prometheus and Tempo data sources. W3C trace context is retained with outbox records and propagated through Kafka. Structured logs carry order transition identifiers. See the [Observability guide](../observability.md) for local configuration and limitations.

The order outbox uses a configurable 100 ms polling delay after a bounded batch. Local measurements and the increased idle database activity are documented in the [performance guide](../performance.md). Redis and an HTTP gateway remain optional until a concrete use case justifies them.

The web workspace lives in `apps/web`. React Router owns navigation and TanStack Query manages server state. Vite proxies local health and operations requests through the same origin. Each service serves its own paginated reads and status totals. The browser never connects to service databases or collects card details. The [Web workspace guide](../web-foundation.md) describes the contracts and deployment boundaries.

The order service exposes persisted saga transitions through an order-scoped snapshot and SSE stream. Reconnection sends a fresh snapshot, and the browser deduplicates by sequence with bounded polling as a fallback. Demo scenarios are allowlisted per order and require the explicit demo profile. See [Saga monitor](../saga-monitor.md).

## Web deployment and testing

The operations SPA is built into a static Nginx image. The same-origin proxy routes API requests to the owning services and streams saga events without buffering. SPA routes fall back to the application entry point. Compose binds the web port to the local host.

Component tests use a simulated DOM for focused interactions. Browser integration tests use a dedicated Compose project, real services and synthetic data. The demo profile is enabled only for that test stack. See [Web integration testing](../web-testing.md) for setup and cleanup.
