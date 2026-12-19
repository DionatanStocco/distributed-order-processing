# Distributed Order Processing

An educational order processing platform exploring reliable asynchronous workflows, inventory reservation and simulated payments.

## Current status

The order service accepts and retrieves orders using PostgreSQL, Flyway migrations and request idempotency. New orders remain `PENDING` until asynchronous processing is implemented. Messaging, inventory, payments and the operations dashboard are planned for later stages.

## Architecture

The order service is the first independently deployable module. The target architecture uses Kafka to exchange commands and outcomes with inventory and payment services. See [ADR 0001](docs/adr/0001-service-architecture.md) for the decision and trade-offs.

## Getting started

Requirements are JDK 21, Docker with Compose, and an internet connection for the first Maven build.

Start PostgreSQL before running the application locally.

```bash
docker compose up -d postgres
```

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

The Maven `verify` command runs HTTP and PostgreSQL integration tests on random ports. Testcontainers starts PostgreSQL automatically and requires a working Docker runtime. GitHub Actions runs the same build with Java 21. For an isolated external test database, set `TEST_DATABASE_URL`, `TEST_DATABASE_USER` and `TEST_DATABASE_PASSWORD` before running Maven. Flyway will apply migrations to that database.

## Roadmap

Next steps include transactional outbox and Kafka messaging, inventory and payment simulation, saga compensation, recovery, observability and an operational dashboard.

This project uses synthetic data for learning and is not a production payment platform.
