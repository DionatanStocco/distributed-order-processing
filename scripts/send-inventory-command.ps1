param(
    [ValidateSet('ReserveInventory', 'ReleaseInventory')][string]$Action = 'ReserveInventory',
    [guid]$OrderId = [guid]::NewGuid(),
    [guid]$EventId = [guid]::NewGuid(),
    [DateTimeOffset]$OccurredAt = [DateTimeOffset]::UtcNow,
    [ValidatePattern('^[A-Z0-9_-]{1,64}$')][string]$Sku = 'BOOK_1',
    [ValidateRange(1, 1000)][int]$Quantity = 2
)

$payload = @{}
if ($Action -eq 'ReserveInventory') {
    $payload = @{ items = @(@{ sku = $Sku; quantity = $Quantity }) }
}
$command = @{
    eventId = $EventId.ToString()
    eventType = $Action
    schemaVersion = 1
    occurredAt = $OccurredAt.UtcDateTime.ToString('o')
    correlationId = $OrderId.ToString()
    causationId = $null
    orderId = $OrderId.ToString()
    payload = $payload
} | ConvertTo-Json -Depth 6 -Compress

"${OrderId}:$command" | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:19092 --topic inventory.commands.v1 --property parse.key=true --property key.separator=:
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Output "OrderId=$OrderId EventId=$EventId OccurredAt=$($OccurredAt.ToString('o'))"
