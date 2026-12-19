# Inventory commands

The inventory service owns its PostgreSQL database. Flyway seeds synthetic stock for `BOOK_1`, `PEN_1` and `NOTEBOOK_1`. The service consumes commands from `inventory.commands.v1` using the order ID as the Kafka key and publishes outcomes to `inventory.outcomes.v1`.

See the [command schema](contracts/inventory-command-v1.schema.json) and [outcome schema](contracts/inventory-outcome-v1.schema.json). `ReserveInventory` carries a list of unique SKU and quantity pairs. `ReleaseInventory` carries an empty payload. Results are `InventoryReserved`, `InventoryRejected` or `InventoryReleased`. The outcome's `causationId` identifies the command event.

## Local demonstration

With Compose running, use PowerShell from the repository root.

```powershell
$orderId = [guid]::NewGuid()
.\scripts\send-inventory-command.ps1 -OrderId $orderId -Sku BOOK_1 -Quantity 2
.\scripts\send-inventory-command.ps1 -Action ReleaseInventory -OrderId $orderId
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:19092 --topic inventory.outcomes.v1 --from-beginning
```

Stop the consumer with Ctrl+C. The topic can contain earlier results. To repeat the same command, supply the original `-EventId` and `-OccurredAt` printed by the script, together with the same action, order ID and items. A new event ID for the same reservation also cannot decrement or restore stock twice.

## Consistency and recovery

The consumer records the inbox entry, reservation, stock changes and outgoing event in one database transaction. It acknowledges the Kafka record after that transaction commits. Stock rows are locked in SKU order and decremented conditionally. A missing or insufficient SKU rejects the whole reservation. A released order cannot be reserved again.

Invalid commands and conflicting reuse of an event ID are recorded in `rejected_messages` with the Kafka location. Infrastructure errors are retried without acknowledging the command. The outbox follows the same lease and retry policy as the [order outbox](outbox.md). After five failures, inspect `inventory_outbox.failed_at` and requeue the specific event after resolving the problem. Outcomes may be delivered more than once.

```sql
SELECT event_id, order_id, failure_count, last_error
FROM inventory_outbox WHERE failed_at IS NOT NULL;

UPDATE inventory_outbox
SET failed_at = NULL, failure_count = 0, last_error = NULL,
    available_at = now(), lease_token = NULL, lease_until = NULL
WHERE event_id = '<event-id>' AND failed_at IS NOT NULL AND published_at IS NULL;
```
