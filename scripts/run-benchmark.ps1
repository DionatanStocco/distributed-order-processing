param(
    [ValidateRange(1, 60000)][int]$RelayDelayMs = 100,
    [ValidateRange(1, 10000)][int]$Orders = 100,
    [ValidateRange(1, 1000)][int]$Vus = 10,
    [switch]$Recovery
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$previousDelay = $env:OUTBOX_RELAY_DELAY_MS
$previousPort = $env:ORDER_HOST_PORT
$run = [guid]::NewGuid().ToString('N')
$scenario = if ($Recovery) { 'TRANSIENT_ONCE' } else { 'APPROVE' }
$changed = $false
Push-Location $root
try {
    if ([string]::IsNullOrWhiteSpace($env:ORDER_HOST_PORT)) {
        $env:ORDER_HOST_PORT = '18080'
    }
    Write-Host "Order service host port: $env:ORDER_HOST_PORT"
    $env:OUTBOX_RELAY_DELAY_MS = "$RelayDelayMs"
    $composeArgs = @('-f', 'compose.yml')
    if ($Recovery) { $composeArgs += @('-f', 'compose.demo.yml') }
    $changed = $true
    docker compose @composeArgs up -d --no-deps order-service
    if ($LASTEXITCODE -ne 0) { throw 'Could not configure order-service' }
    docker compose exec -T inventory-postgres psql -U inventory -d inventory -v ON_ERROR_STOP=1 `
        -c "INSERT INTO stock(sku,available) VALUES ('PERF_BOOK',1000000) ON CONFLICT (sku) DO UPDATE SET available=EXCLUDED.available;"
    if ($LASTEXITCODE -ne 0) { throw 'Could not seed synthetic inventory' }
    $bench = Join-Path $root 'benchmarks'
    $results = Join-Path $bench 'results'
    New-Item -ItemType Directory -Force $results | Out-Null
    $prefix = "delay$RelayDelayMs-$run"
    $metadata = @{
        run = $run; relayDelayMs = $RelayDelayMs; scenario = $scenario; orders = $Orders; vus = $Vus
        warmupOrders = 20; k6 = 'grafana/k6:1.2.3'; os = [Environment]::OSVersion.VersionString
        logicalProcessors = [Environment]::ProcessorCount; utc = [DateTime]::UtcNow.ToString('o')
        dockerResources = (docker info --format '{{.NCPU}} CPUs; {{.MemTotal}} bytes')
        dataset = 'PERF_BOOK, quantity 1, BRL 19.90; synthetic inventory reset to 1000000'
    }
    $metadata | ConvertTo-Json | Set-Content -Encoding UTF8 (Join-Path $results "$prefix-environment.json")
    $workloads = ,@('warmup', 'completion', '5', '20')
    if ($Recovery) {
        $workloads += ,@('replay', 'replay', "$Vus", "$Orders")
    } else {
        $workloads += ,@('submission', 'submission', "$Vus", "$Orders")
        $workloads += ,@('completion', 'completion', "$Vus", "$Orders")
    }
    foreach ($workload in $workloads) {
        $name, $mode, $users, $count = $workload
        docker run --rm --network distributed-order-processing_default `
            --mount "type=bind,source=$bench,target=/bench" `
            -e BASE_URL=http://order-service:8080 -e "RUN_ID=$run-$name" -e "MODE=$mode" `
                -e "VUS=$users" -e "ORDERS=$count" -e "DEMO_SCENARIO=$(if ($Recovery) { 'TRANSIENT_ONCE' } else { '' })" grafana/k6:1.2.3 run --quiet `
            --summary-export="/bench/results/$prefix-$name.json" /bench/orders.js
        if ($LASTEXITCODE -ne 0) { throw "k6 failed for $name" }
        # Let accepted submissions finish before starting the next workload.
        $deadline = [DateTime]::UtcNow.AddMinutes(10)
        do {
            $pending = docker compose exec -T postgres psql -U orders -d orders -At -v ON_ERROR_STOP=1 `
                -c "SELECT count(*) FROM orders WHERE idempotency_key LIKE '$run-$name-%' AND status NOT IN ('CONFIRMED','REJECTED','CANCELLED');"
            if ($LASTEXITCODE -ne 0) { throw 'Could not check order completion' }
            if ([int]$pending -eq 0) { break }
            if ([DateTime]::UtcNow -ge $deadline) { throw "Orders did not drain for $name" }
            Start-Sleep -Seconds 2
        } while ($true)
    }
} finally {
    $env:OUTBOX_RELAY_DELAY_MS = $previousDelay
    try {
        if ($changed) {
            docker compose up -d --no-deps order-service
            if ($LASTEXITCODE -ne 0) { Write-Warning 'Could not restore order-service configuration' }
        }
    } finally {
        $env:ORDER_HOST_PORT = $previousPort
        Pop-Location
    }
}
