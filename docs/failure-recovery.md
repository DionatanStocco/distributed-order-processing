# Failure recovery runbook

## Policy

Kafka listeners retry transient processing failures twice, one second apart. Invalid envelopes are recorded in the owning database and routed directly to the source topic's `.dlt` topic. If the database is unavailable, recording evidence also fails and the transient retry policy applies. The source offset is committed after successful processing or acknowledged DLT publication. A failed DLT send keeps the source record eligible for redelivery. Retries can repeat after a consumer restart or failed DLT publication.

DLT records preserve the original key and value and include `source-topic`, `source-partition`, `source-offset`, `failure-type` and `failed-at` headers. Local topics have three partitions. Outbox relays stop after five failed publications and retain the failed row for operator recovery.

The order service checks for stalled compensation, unresolved payment and failed order outbox rows every 30 seconds. Open records appear in `recovery_incidents`. The payment reconciler continues querying the payment service for a definitive result. Missing or ambiguous payments remain pending. A stalled compensation remains visible until release is confirmed.

## Investigate

1. Restore the failed dependency and inspect service logs with `docker compose logs`.
2. Check `recovery_incidents`, the order's `saga_transitions`, and the owning service's inbox and outbox. Check actual reservation and payment state before replaying.
3. Inspect the DLT and note the source topic, partition and DLT offset.

```powershell
docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:19092 --topic inventory.commands.v1.dlt --from-beginning --property print.key=true --property print.partition=true --property print.offset=true --property print.headers=true --max-messages 10 --timeout-ms 10000
```

## Replay a dead letter

The replay endpoint is disabled by default. Enable it only on a trusted local instance. It has no authentication and is unsuitable for public deployment. Set `RECOVERY_REPLAY_ENABLED=true` and recreate `order-service`, keeping any existing host port settings. Use the source topic name, DLT partition and DLT offset from the inspection.

```powershell
$env:RECOVERY_REPLAY_ENABLED = 'true'
docker compose up -d --force-recreate order-service
$request = @{
    topic = 'inventory.commands.v1'
    partition = 0
    offset = 0
    operator = 'local-operator'
    reason = 'Database restored and reservation state verified'
    execute = $false
}
Invoke-RestMethod -Method Post -Uri http://localhost:8080/internal/recovery/replays -ContentType application/json -Body ($request | ConvertTo-Json)
```

Use the configured order host port if it differs from 8080. Review the preview, replace the example coordinates with the intended record, then set `execute` to `$true` and repeat the request. Replay preserves the event ID and key, and appends to the original partition. The audit table `recovery_replay_audit` prevents a second attempt for the same DLT coordinate. A crash or send timeout can leave `PREPARED` or `UNCERTAIN`. Investigate the source topic and business state before manual intervention. Disable the endpoint afterwards by setting the variable to `false` and recreating the service.

Invalid envelopes cannot be replayed by this endpoint. Investigate the producer and correct the contract through a reviewed procedure. Preserve business identity and check for prior effects before issuing any replacement.

## Requeue a failed outbox record

Use the owning service's event ID. The script previews by default and changes only a failed, unpublished, unleased row. Execution resets its retry count and records the operator and reason in the owning database in the same transaction.

```powershell
.\scripts\requeue-outbox.ps1 -Service inventory -EventId '<event-uuid>'
.\scripts\requeue-outbox.ps1 -Service inventory -EventId '<event-uuid>' -Operator 'local-operator' -Reason 'Broker restored' -Execute
```

Supported services are `order`, `inventory` and `payment`. The relay may publish more than once after an uncertain broker acknowledgement. Consumers use inbox and business uniqueness checks to prevent repeated effects.

## Synchronous dependency

Payment reconciliation uses a bounded HTTP timeout and a scheduled follow-up. A circuit breaker is deferred because this local, low-frequency read path already limits request time and keeps unresolved payments pending. Production deployments need authentication, access control, monitoring, retention policies and an assessment of dependency load.
