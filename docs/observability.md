# Observability

## Local stack

Run `docker compose up -d --build` from the project directory. Grafana is available at `http://localhost:3000`, Prometheus at `http://localhost:9090` and Tempo at `http://localhost:3200`. The local Grafana login is `admin` / `local-grafana`. Override host ports with `GRAFANA_HOST_PORT`, `PROMETHEUS_HOST_PORT`, `TEMPO_HOST_PORT` and `OTLP_HOST_PORT` when needed.

Open the **Distributed Order Processing** dashboard in Grafana. Submit synthetic orders with `./scripts/test-saga.ps1`. The panels refresh every 15 seconds. In Grafana Explore, select the Tempo data source and search for the order service. Inspect JSON logs with `docker compose logs order-service inventory-service payment-service`.

If Windows cannot bind port 8080, set `$env:ORDER_HOST_PORT='18080'` before starting Compose. The test script uses this variable when `-BaseUrl` is omitted. Keep the variable set in each PowerShell session that runs Compose or the script.

## Signals

Each service exposes `/actuator/prometheus` and `/actuator/health`. Prometheus scrapes the three services every 15 seconds. Metrics include terminal order counts by status, the oldest pending order age, pending outbox count and age, failed outbox rows, retained publication failures and consumer errors by topic. The retained retry gauge sums current outbox rows and can decrease after an operator requeues a row. Database sampling runs every 15 seconds; a value of zero for `observability_database_sample` indicates a failed sample and the business gauges become NaN.

Metric labels use bounded status and topic values. Order IDs belong in structured logs and event payloads. The order transition log includes the order ID, previous and new status, and cause event ID. Console logs use the ECS JSON format.

HTTP requests receive a trace context through Micrometer Tracing and OpenTelemetry. Outbox rows retain the W3C `traceparent` captured in the local transaction. The relay sends that header to Kafka, and listener observations restore the context for subsequent processing. Payment retries retain the original context. Tempo receives OTLP HTTP spans on port 4318 inside Compose. Existing outbox rows created before the migration have no trace context.

## Troubleshooting

Check Prometheus **Status → Target health** for scrape failures and query `observability_database_sample` for database sampling failures. Check service logs and Tempo availability if traces are missing. Local sampling defaults to 100 percent and can be changed with `TRACE_SAMPLING_PROBABILITY`. Applications running directly on the host send traces to `http://localhost:4318/v1/traces` unless `OTLP_TRACES_ENDPOINT` is set.

The stack is intended for local learning. Production deployments need authentication, transport security, retention limits and sampling appropriate to their traffic. Tracing export failures do not roll back business transactions.
