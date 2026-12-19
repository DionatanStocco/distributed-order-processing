# Outbox operations

## Flow

The order service inserts the order, its items and an `OrderSubmitted` outbox row in one PostgreSQL transaction. An idempotent HTTP replay does not enqueue another event. The relay claims one pending row using `FOR UPDATE SKIP LOCKED` and a 60 second lease. It publishes the stored JSON with the order ID as the Kafka key and marks the row published only after Kafka acknowledges it with `acks=all`.

If the process stops after acknowledgement and before the database update, the lease expires and the same event can be sent again. The event ID stays the same. Consumers must store the event ID and their business changes in one local transaction. Kafka ordering is limited to a partition.

## Retry and recovery

Failures are retried after 1, 2, 4 and 8 seconds. After five failed attempts, the row is retained with `failed_at` and is no longer polled. A crash without a recorded failure leaves the row available after its lease expires. Inspect failed rows with the following query on the local order database.

```sql
SELECT event_id, order_id, failure_count, last_error, failed_at
FROM event_outbox WHERE failed_at IS NOT NULL;
```

After resolving the broker problem, an operator can requeue a specific failed event. Publication may already have occurred if the acknowledgement was lost, so consumers must tolerate duplicates.

```sql
UPDATE event_outbox
SET failed_at = NULL, failure_count = 0, last_error = NULL,
    available_at = now(), lease_token = NULL, lease_until = NULL
WHERE event_id = '<event-id>' AND failed_at IS NOT NULL AND published_at IS NULL;
```

## Local Kafka

Compose runs a single broker with replication factor 1 for the local demo. The `kafka-init` service creates the event and inventory topics. Host applications connect to `localhost:9092`, and Compose services connect to `kafka:19092`. Set `KAFKA_HOST_PORT` before starting Compose to change the host port. Set `KAFKA_BOOTSTRAP_SERVERS` to the matching address when running applications on the host. The broker uses plaintext connections and is intended for local use. Its data is ephemeral when the container is removed.

Version 1 uses the [event schema](contracts/order-submitted-v1.schema.json). Add optional fields compatibly. Changes to existing field meanings or required fields need a new version and migration plan.
