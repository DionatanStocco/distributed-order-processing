# Payment simulation

The payment service simulates one operation per order. It never calls a payment provider or accepts card data. It consumes `ProcessPayment` from `payment.commands.v1` using the order ID as the Kafka key and publishes terminal outcomes to `payment.outcomes.v1`.

The [command](contracts/payment-command-v1.schema.json) and [outcome](contracts/payment-outcome-v1.schema.json) schemas describe version 1. `APPROVE` and `DECLINE` complete immediately. `TRANSIENT_ONCE` persists `RETRY_PENDING` on the first attempt, then a worker approves it on the second attempt after at least one second. No terminal event is emitted while the operation is pending.

## Local demonstration

Start the service and its dependencies with `docker compose up --build payment-service`. If port 9092 is occupied, set `KAFKA_HOST_PORT` as described in the README before starting Compose.

In another PowerShell terminal from the repository root, send a synthetic command.

```powershell
$orderId = [guid]::NewGuid()
.\scripts\send-payment-command.ps1 -OrderId $orderId -Amount '39.80' -Scenario TRANSIENT_ONCE
Invoke-RestMethod "http://localhost:8084/payments/$orderId"
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:19092 --topic payment.outcomes.v1 --from-beginning
```

The query returns the persisted operation, status and attempt count. A fast retry may complete before the first query. Stop the consumer with Ctrl+C. Use a new order ID for a different scenario. To replay the same command, reuse its event ID and timestamp as printed by the script.

## Recovery

The inbox, operation and terminal outbox event are committed in one local transaction. A retry of the same command or another command with the same order and payment details cannot create a second operation. Conflicting details are quarantined. The query provides the persisted state for reconciliation after an uncertain response.

The outbox uses the same lease and retry policy as the [order outbox](outbox.md). Inspect `payment_outbox` for rows with `failed_at` after a broker outage. Once the broker is available, requeue a specific failed event by clearing `failed_at`, `failure_count`, `last_error`, `lease_token` and `lease_until` and setting `available_at` to `now()`. Consumers must tolerate repeated outcomes.
