# Distributed Order Processing

An educational order processing platform exploring reliable asynchronous workflows, inventory reservation and simulated payments.

## Current status

The repository currently contains the Maven foundation and an order service with a health endpoint. Order submission, persistence, messaging, inventory, payments and the operations dashboard are planned for later stages.

## Architecture

The order service is the first independently deployable module. The target architecture uses Kafka to exchange commands and outcomes with inventory and payment services. See [ADR 0001](docs/adr/0001-service-architecture.md) for the decision and trade-offs.

## Getting started

Requirements are JDK 21 and an internet connection for the first Maven build.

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

Alternatively, with Docker Compose installed, start the service with `docker compose up --build` and stop it with `docker compose down`. Compose binds port 8080 to the local machine.

## Testing

The Maven `verify` command runs the service smoke test, which starts the application on a random port and checks its health endpoint. GitHub Actions runs the same build with Java 21.

## Roadmap

Next steps include order persistence and request idempotency, transactional outbox and Kafka messaging, inventory and payment simulation, saga compensation, recovery, observability and an operational dashboard.

This project uses synthetic data for learning and is not a production payment platform.
