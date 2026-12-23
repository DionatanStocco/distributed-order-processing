# Performance benchmarks

## Scope and prerequisites

Run the full local Compose stack with `docker compose up -d --build` from the project directory. The benchmark uses the Compose network and the pinned `grafana/k6:1.2.3` image. It requires PowerShell and Docker access. Use an isolated local environment. The runner recreates the order service with the selected settings, seeds or resets the synthetic `PERF_BOOK` stock to 1,000,000 and creates persistent orders and payments. It restores the previous environment settings afterward and does not remove the generated data.

```powershell
.\scripts\run-benchmark.ps1 -RelayDelayMs 1000
.\scripts\run-benchmark.ps1 -RelayDelayMs 100
.\scripts\run-benchmark.ps1 -RelayDelayMs 100 -Recovery -Orders 20 -Vus 5
```

The runner uses host port `18080` when `ORDER_HOST_PORT` is unset. Set it in the shell to choose another available port. The same port is used when restoring the service configuration, and the original shell variable is restored afterward. The benchmark itself calls `order-service:8080` inside Docker. The runner writes k6 JSON summaries and environment metadata under `benchmarks/results` with unique run IDs. The recorded results use descriptive filenames.

## Method

Each run waits for order-service health and performs a 20-order, 5-user warmup. The default measured workloads use 100 orders and 10 concurrent virtual users. Submission measures HTTP acceptance. Completion polls each order every 500 ms until it is confirmed or the timeout is reached. The runner waits for each workload's orders to reach a terminal state before starting the next one. Replay submits the same idempotency key twice and checks that the same order is returned. With `-Recovery`, the runner enables the demo profile and requests `TRANSIENT_ONCE` per order. The payment worker retries the simulated failure.

The workload uses a fixed number of iterations shared across virtual users. Reported throughput is completed iterations per second during the workload. Completion latency includes the polling interval and measures client-observed time from submission to terminal status. Submission latency uses k6's tagged HTTP duration. Readiness requests appear in overall HTTP metrics, so use the `name:submit` submetric for submission latency. Percentiles are p50, p95 and p99. Failed checks or order failures fail the run.

Negative completion durations are counted as invalid timing samples and fail the run. Investigate host or Docker clock adjustments and repeat the measurement. Negative values in k6's built-in HTTP timing metrics also invalidate those timing statistics.

## Optimization and limitations

The order outbox previously waited 1,000 ms after each bounded poll. The default is now 100 ms, configurable through `OUTBOX_RELAY_DELAY_MS`. The relay still publishes at most 20 events per poll and retains its existing leases, retries and acknowledgement handling. More frequent polling increases idle database activity. Other services retain their own polling intervals.

Redis is not included because this workload has no demonstrated reusable read bottleneck and cached order status could be stale. A gateway is deferred until routing or cross-cutting HTTP requirements justify another deployment. Neither is required for the asynchronous workflow.

These local, short, closed-model runs are sensitive to Docker scheduling, shared resources, database state and polling resolution. They do not establish production capacity or a sustained throughput guarantee. Repeat runs on a controlled environment before drawing broader conclusions.

## Recorded run

The checked-in summaries were collected on Windows with Docker reporting 12 CPUs and 3,953,938,432 bytes of memory. Both configurations used the same synthetic dataset and workload. Each row represents one measured run after warmup. Results are in [benchmarks/results](../benchmarks/results).

| Relay delay | Submission orders/s | Submission p50 / p95 / p99 (ms) | Completion orders/s | Completion p50 / p95 / p99 (s) | Order failures |
| --- | ---: | --- | ---: | --- | ---: |
| 1,000 ms | 161.85 | 33.11 / 181.55 / 192.06 | 3.10 | 3.04 / 6.62 / 6.63 | 0 |
| 100 ms | 485.39 | 16.88 / 30.04 / 38.14 | 5.67 | 2.03 / 2.06 / 2.35 | 0 |

The completion workload improved in this run. The short submission workload also varied substantially, and its difference cannot be attributed to the relay setting alone. The recovery run used 20 orders and 5 users, returned the same IDs on replay, and completed with zero order failures. The payment database showed 40 approved transient operations with two attempts, including the 20 warmup orders.
