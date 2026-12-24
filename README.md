# Distributed Order Processing

An educational order processing platform exploring reliable asynchronous workflows, inventory reservation and simulated payments.

## Current status

The order service accepts orders and coordinates a persisted saga through Kafka. Inventory reserves or releases stock, and the payment simulator approves, declines or retries a simulated payment. Each service owns its database. Terminal order events trigger a simulated notification delivery record.

## Architecture

The order service owns the order database and publishes `OrderSubmitted` events through a polling outbox. The target architecture uses Kafka to exchange commands and outcomes with inventory and payment services. See [ADR 0001](docs/adr/0001-service-architecture.md) and [Outbox operations](docs/outbox.md).

## Getting started

Requirements are JDK 21, Docker with Compose, and an internet connection for the first Maven build.

Start PostgreSQL and Kafka before running the order application locally. Compose also creates the event topics.

Compose uses the project name `distributed-order-processing`. Older runs made under the default name `project` retain their original volumes. Stop any old containers using the same host ports before starting this stack. Existing volumes are not migrated automatically.

If port 9092 is occupied, set `$env:KAFKA_HOST_PORT='19092'` in PowerShell before starting Compose. For applications running directly on the host, also set `$env:KAFKA_BOOTSTRAP_SERVERS='localhost:19092'`. Compose services continue to use `kafka:19092` internally.

```bash
docker compose up -d postgres kafka kafka-init
```

To run the inventory service in a separate terminal, start its database with `docker compose up -d inventory-postgres` and run `sh ./mvnw -pl services/inventory-service spring-boot:run` on Linux or macOS. On Windows use `.\mvnw.cmd -pl services/inventory-service spring-boot:run`. Alternatively, `docker compose up --build` starts both services and their dependencies.

On Linux or macOS, run:

```bash
sh ./mvnw verify
sh ./mvnw -pl services/order-service spring-boot:run
```

On Windows PowerShell, run:

```powershell
.\mvnw.cmd verify
.\mvnw.cmd -pl services/order-service spring-boot:run
```

In another terminal, request `http://localhost:8080/actuator/health`. The expected response is `{"status":"UP"}`. Stop the service with Ctrl+C.

Alternatively, start the full application with `docker compose up --build`. Stop containers with `docker compose down`. The database volume is retained. Compose binds ports to the local machine.

## Order API

Send a request with a unique `Idempotency-Key` header.

```bash
curl -i http://localhost:8080/orders \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: demo-order-001' \
  -d '{"currency":"BRL","items":[{"sku":"BOOK_1","quantity":2,"unitPrice":19.90}]}'
```

In PowerShell, use the following request.

```powershell
$body = '{"currency":"BRL","items":[{"sku":"BOOK_1","quantity":2,"unitPrice":19.90}]}'
Invoke-RestMethod -Method Post -Uri http://localhost:8080/orders -Headers @{ 'Idempotency-Key' = 'demo-order-001' } -ContentType 'application/json' -Body $body
```

The response is `202 Accepted` with a `Location` header pointing to `/orders/{id}`. Use `GET /orders/{id}` to retrieve the order. Repeating the same key and payload returns the same order. Reusing the key with a different payload returns `409 Conflict`. Invalid requests return `400` and unknown IDs return `404`.

Keys are global within this local demo. Items must have unique uppercase SKUs, quantities from 1 to 1000 and positive prices with at most two decimal places. Supported currencies are BRL, USD and EUR. Database connection settings can be overridden with `ORDER_DB_URL`, `ORDER_DB_USER` and `ORDER_DB_PASSWORD`.

## Testing

The Maven `verify` command runs HTTP, PostgreSQL and Kafka integration tests. Testcontainers requires a working Docker runtime. GitHub Actions runs the same build with Java 21. For the HTTP tests, an isolated external database can be configured with `TEST_DATABASE_URL`, `TEST_DATABASE_USER` and `TEST_DATABASE_PASSWORD`. The Kafka tests still use containers.

## Events

`OrderSubmitted` version 1 is sent to `orders.submitted.v1` with the order ID as the Kafka key. See the [JSON schema](docs/contracts/order-submitted-v1.schema.json). Publication can be repeated after a crash. Consumers must deduplicate using `eventId` and protect their own business operations.

Inventory consumes `ReserveInventory` and `ReleaseInventory` from `inventory.commands.v1` and publishes results to `inventory.outcomes.v1`. For a local demonstration, see [Inventory commands](docs/inventory.md).

Payment consumes `ProcessPayment` from `payment.commands.v1` and publishes results to `payment.outcomes.v1`. Its reconciliation endpoint is `GET /payments/{orderId}`. See [Payment simulation](docs/payments.md) for examples.

## Roadmap

The [Web workspace guide](docs/web-foundation.md) explains the React and TypeScript setup, operations dashboard, order creation and tracking, inventory and simulated payment views. See the [OpenAPI contract](docs/contracts/operations.openapi.yaml) for service endpoints.

The [Saga monitor guide](docs/saga-monitor.md) covers persisted timelines, SSE recovery and the opt-in demo profile for payment rejection and retry scenarios.

For local web development, set `$env:ORDER_HOST_PORT = '18080'`, run `docker compose up -d --build`, then run `npm.cmd ci` and `npm.cmd run dev` from `apps/web`.

The full Compose stack also serves the static operations workspace at `http://localhost:3001`. The web container proxies API requests to the internal services and supports direct navigation to SPA routes. See [Web integration testing](docs/web-testing.md) for isolated browser tests and demo setup.

The [Saga guide](docs/saga.md) explains transitions, compensation, reconciliation and local testing. The [Recovery runbook](docs/failure-recovery.md) covers bounded retries, dead letters, audited replay and stalled workflows. The [Observability guide](docs/observability.md) covers Prometheus, Grafana, Tempo and structured logs. [Performance benchmarks](docs/performance.md) include reproducible k6 workloads and local results.

This project uses synthetic data for learning and is not a production payment platform.
