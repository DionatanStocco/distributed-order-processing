# Distributed Order Processing

An educational, event-driven order platform with inventory reservations, simulated payments and a live operations workspace. It demonstrates how independently owned databases, Kafka messaging and compensating actions handle partial failures.

![Operations overview showing live service health and processing totals](docs/images/operations-dashboard.png)

## What works

- Submit orders with idempotency keys and track their persisted Saga history.
- Reserve inventory atomically, simulate payment approval or rejection, and release stock after a rejected payment.
- Publish through transactional outboxes, deduplicate incoming events and recover failed messages through bounded retries and dead-letter topics.
- Inspect orders, stock, payments and service health in a React workspace. Saga updates use server-sent events with snapshot recovery and bounded polling.
- Inspect engineering telemetry in Grafana, Prometheus and Tempo.

This is a local learning system with synthetic data. Payments and notifications are simulated. It has no production authentication, authorization or TLS.

## Architecture

```mermaid
flowchart LR
  Browser[Operations workspace] --> Proxy[Nginx web proxy]
  Proxy --> Orders[Order service / Saga]
  Proxy --> Inventory[Inventory service]
  Proxy --> Payments[Payment simulator]
  Orders --> ODB[(Order PostgreSQL)]
  Inventory --> IDB[(Inventory PostgreSQL)]
  Payments --> PDB[(Payment PostgreSQL)]
  Orders <--> Kafka[Kafka]
  Inventory <--> Kafka
  Payments <--> Kafka
  Kafka --> Notifications[Notification consumer in order service]
```

The order service coordinates the workflow. Inventory and payment services own their data and exchange commands and outcomes through Kafka. Each service commits its business changes and outbox records locally. See [service ownership](docs/adr/0001-service-architecture.md), [delivery and compensation](docs/adr/0002-delivery-and-compensation.md) and [web boundary](docs/adr/0003-web-boundary.md).

## Quickstart

Install Docker with Compose and ensure the host ports in `compose.yml` are free. The first build downloads images and dependencies. Java and Node are only needed for local development and tests.

From the repository root in PowerShell:

```powershell
$env:ORDER_HOST_PORT = '18080'
docker compose up -d --build
docker compose ps
Invoke-RestMethod http://localhost:18080/operations/health
```

Open [the operations workspace](http://localhost:3001). Service health should report `UP`. Grafana is at [localhost:3000](http://localhost:3000) and uses the local credentials documented in [Observability](docs/observability.md).

If port 9092 is occupied, set `$env:KAFKA_HOST_PORT = '19092'` before starting. Use `WEB_HOST_PORT`, `GRAFANA_HOST_PORT`, `PROMETHEUS_HOST_PORT`, `TEMPO_HOST_PORT` and `OTLP_HOST_PORT` to change their respective host ports. Keep environment overrides in the same shell. Other database and service ports are listed in Compose.

Stop the stack with `docker compose down`. Database volumes are retained. Avoid `down --volumes` when you need the data.

### Try approval and compensation

1. In **Orders**, submit a synthetic order for `BOOK_1` and open **View saga timeline**. The order should reach `CONFIRMED`.
2. To enable failure simulation locally, run `docker compose -f compose.yml -f compose.demo.yml up -d --build order-service`.
3. Create another order with **Demo payment scenario → DECLINE**. Its timeline should show `COMPENSATING` then `CANCELLED`. Check **Inventory** to see the released stock.
4. Disable the demo with `docker compose up -d --build order-service`.

The default profile rejects demo scenario headers. The demo profile permits only the documented per-order scenarios. See [Saga monitor](docs/saga-monitor.md) for retry behavior and stream limits.

## API walkthrough

Create and replay an order with the same key and body:

```powershell
$key = [guid]::NewGuid().ToString()
$body = '{"currency":"BRL","items":[{"sku":"BOOK_1","quantity":2,"unitPrice":19.90}]}'
$headers = @{ 'Idempotency-Key' = $key }
$order = Invoke-RestMethod -Method Post -Uri http://localhost:18080/orders -Headers $headers -ContentType 'application/json' -Body $body
Invoke-RestMethod -Method Post -Uri http://localhost:18080/orders -Headers $headers -ContentType 'application/json' -Body $body
Invoke-RestMethod "http://localhost:18080/orders/$($order.id)/saga"
```

The first request returns HTTP 202. Replaying returns the same order ID. Reusing the key with different details returns 409. For a declined payment, enable the demo profile above and run `./scripts/test-saga.ps1 -Scenario DECLINE -ExpectedStatus CANCELLED` with `ORDER_HOST_PORT` set.

See the [OpenAPI contract](docs/contracts/operations.openapi.yaml) and [web API guide](docs/web-foundation.md) for endpoints and pagination.

## Reliability and limits

Delivery is at least once. A relay can publish and crash before marking an outbox row sent, so consumers deduplicate events and protect business operations with unique records. Each service uses local transactions. Cross-service state converges asynchronously.

A declined payment requests inventory release. Cancellation is recorded after release is confirmed. An ambiguous payment remains pending while the reconciler checks the payment service. Persistent failures can require operator intervention. Browser streams are best effort and recover from persisted snapshots.

The demo uses loopback bindings and local credentials. Do not expose it to the internet. Production would require identity, authorization, encrypted transport, secret management, operational controls and stronger deployment isolation. See the [recovery runbook](docs/failure-recovery.md).

## Tests

With JDK 21 and Docker:

```powershell
.\mvnw.cmd --batch-mode verify
```

With Node 22 and npm, from `apps/web`:

```powershell
npm.cmd ci
npm.cmd run lint
npm.cmd run typecheck
npm.cmd run test
npm.cmd run build
```

The [browser testing guide](docs/web-testing.md) starts a separate Compose project and runs Playwright against real services. It covers approval, duplicate requests, compensation, stream recovery, unavailable APIs and keyboard accessibility. GitHub Actions is configured to run the builds and browser checks on pushes and pull requests.

## Observability and performance

The operations workspace shows business workflows. Grafana shows engineering telemetry. Use the [observability guide](docs/observability.md) for dashboards, traces and logs. The [performance guide](docs/performance.md) records local k6 measurements, the test environment and limitations. Those short runs do not establish production capacity.

## Repository guide

| Path | Purpose |
| --- | --- |
| `services/` | Order, inventory and payment services |
| `libraries/` | Shared messaging recovery and observability infrastructure |
| `apps/web/` | React, TypeScript, tests and static web proxy |
| `observability/` | Grafana, Prometheus and Tempo configuration |
| `scripts/` and `benchmarks/` | Local demonstrations and k6 workloads |
| `docs/` | Architecture decisions, contracts and runbooks |

For setup failures, check `docker compose ps` and `docker compose logs kafka-init order-service inventory-service payment-service web`. Port conflicts usually require stopping the conflicting local stack or changing the supported host-port overrides. See [web testing](docs/web-testing.md) and [Saga operations](docs/saga.md) for diagnosis.

## License

[MIT](LICENSE)
