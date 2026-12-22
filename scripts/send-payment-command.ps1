param(
    [guid]$OrderId = [guid]::NewGuid(),
    [guid]$EventId = [guid]::NewGuid(),
    [DateTimeOffset]$OccurredAt = [DateTimeOffset]::UtcNow,
    [string]$Amount = '39.80',
    [ValidateSet('BRL', 'USD', 'EUR')][string]$Currency = 'BRL',
    [ValidateSet('APPROVE', 'DECLINE', 'TRANSIENT_ONCE')][string]$Scenario = 'APPROVE'
)

if ($Amount -notmatch '^\d{1,22}(\.\d{1,2})?$') {
    throw 'Amount must be a positive decimal with at most two decimal places.'
}
$decimalAmount = [decimal]::Parse($Amount, [System.Globalization.CultureInfo]::InvariantCulture)
if ($decimalAmount -le 0) { throw 'Amount must be positive.' }
$command = @{
    eventId = $EventId.ToString()
    eventType = 'ProcessPayment'
    schemaVersion = 1
    occurredAt = $OccurredAt.UtcDateTime.ToString('o')
    correlationId = $OrderId.ToString()
    causationId = $null
    orderId = $OrderId.ToString()
    payload = @{ amount = $decimalAmount; currency = $Currency; scenario = $Scenario }
} | ConvertTo-Json -Depth 6 -Compress

"${OrderId}:$command" | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:19092 --topic payment.commands.v1 --property parse.key=true --property key.separator=:
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Output "OrderId=$OrderId EventId=$EventId OccurredAt=$($OccurredAt.ToString('o'))"
