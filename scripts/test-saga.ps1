param(
    [string]$Sku = 'BOOK_1',
    [int]$Quantity = 2,
    [string]$ExpectedStatus = 'CONFIRMED',
    [ValidateSet('DEFAULT', 'DECLINE', 'TRANSIENT_ONCE')][string]$Scenario = 'DEFAULT',
    [string]$BaseUrl = $(if ($env:ORDER_HOST_PORT) { "http://localhost:$env:ORDER_HOST_PORT" } else { 'http://localhost:8080' }),
    [int]$TimeoutSeconds = 90
)

$ErrorActionPreference = 'Stop'
$body = @{
    currency = 'BRL'
    items = @(@{ sku = $Sku; quantity = $Quantity; unitPrice = 19.90 })
} | ConvertTo-Json -Depth 5
$key = [guid]::NewGuid().ToString()
$headers = @{ 'Idempotency-Key' = $key }
if ($Scenario -ne 'DEFAULT') { $headers['X-Demo-Payment-Scenario'] = $Scenario }
$order = Invoke-RestMethod -Method Post -Uri "$BaseUrl/orders" -ContentType 'application/json' `
    -Headers $headers -Body $body
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
do {
    $current = Invoke-RestMethod -Uri "$BaseUrl/orders/$($order.id)"
    if ($current.status -in @('CONFIRMED', 'REJECTED', 'CANCELLED')) {
        if ($current.status -ne $ExpectedStatus) {
            throw "Expected $ExpectedStatus, received $($current.status) for $($order.id)"
        }
        $current
        return
    }
    Start-Sleep -Seconds 2
} while ((Get-Date) -lt $deadline)
throw "Order $($order.id) remains $($current.status) after $TimeoutSeconds seconds"
