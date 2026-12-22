param(
    [Parameter(Mandatory=$true)][ValidateSet('order','inventory','payment')][string]$Service,
    [Parameter(Mandatory=$true)][guid]$EventId,
    [string]$Operator = '',
    [string]$Reason = '',
    [switch]$Execute
)

$ErrorActionPreference = 'Stop'
$targets = @{
    order = @('postgres', 'orders', 'orders', 'event_outbox')
    inventory = @('inventory-postgres', 'inventory', 'inventory', 'inventory_outbox')
    payment = @('payment-postgres', 'payments', 'payments', 'payment_outbox')
}
if ($Execute -and ([string]::IsNullOrWhiteSpace($Operator) -or [string]::IsNullOrWhiteSpace($Reason))) {
    throw 'Operator and Reason are required for execution.'
}
if ($Operator.Length -gt 100 -or $Reason.Length -gt 300) { throw 'Audit fields exceed allowed length.' }
$target = $targets[$Service]
$mode = if ($Execute) { 'true' } else { 'false' }
$sql = Get-Content -Raw (Join-Path $PSScriptRoot 'requeue-outbox.sql')
$sql | docker compose exec -T $target[0] psql -U $target[1] -d $target[2] -v ON_ERROR_STOP=1 `
    -v "outbox_table=$($target[3])" -v "event_id=$EventId" -v "operator=$Operator" -v "reason=$Reason" -v "execute=$mode" -f -
if ($LASTEXITCODE -ne 0) { throw 'Outbox recovery failed.' }
