# Saga monitor

The order service exposes `GET /orders/{id}/saga` and `GET /orders/{id}/saga/stream`. The snapshot contains the order ID, current status, creation time and persisted transitions. Each transition includes a sequence string, previous and next status, and timestamp. Unknown orders return 404.

The stream uses server-sent events. Each connection starts with a `snapshot` event and then sends `transition` events with sequence IDs. Reconnecting obtains a fresh snapshot, including when the client supplies `Last-Event-ID`. Sequence IDs are database-wide and can have gaps for a given order. The browser deduplicates by sequence. Streams have a 60-second timeout, a 64-connection limit per instance and periodic keepalives. The browser falls back to bounded polling, retries the stream and offers manual resume after 20 polling cycles. Terminal orders stop receiving updates. This local transport does not provide durable message delivery to browsers.

## Local scenarios

The default profile rejects the `X-Demo-Payment-Scenario` header. To enable the allowlisted per-order `DECLINE` and `TRANSIENT_ONCE` scenarios, start the order service with the demo profile. From the project root, using the host-build option if Docker cannot resolve Maven Central:

```powershell
$env:ORDER_HOST_PORT = '18080'
.\mvnw.cmd --batch-mode -DskipTests package
docker compose -f compose.yml -f compose.prebuilt.yml -f compose.demo.yml up -d --build
Set-Location apps/web
npm.cmd run dev
```

Choose a demo scenario when creating a new synthetic order. A declined payment should lead to `COMPENSATING` and then `CANCELLED` after inventory is released. Verify the reservation and stock views. A transient scenario retries the simulated payment before approval. Reusing an idempotency key with a different scenario returns 409.

To disable the demo profile, return to the project root and recreate the order service without the demo override.

```powershell
docker compose -f compose.yml -f compose.prebuilt.yml up -d --force-recreate order-service
```

The default scenario is approval. The benchmark recovery workload opts into the demo profile and sends the transient scenario per order. The demo profile does not change previously created orders.

The browser health view uses each service's `GET /operations/health`, which returns only a status code in the JSON body and a 200 or 503 HTTP response. It excludes component details and credentials.
