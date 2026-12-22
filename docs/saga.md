# Order saga

The order service consumes `OrderSubmitted`, sends `ReserveInventory`, then sends `ProcessPayment` after `InventoryReserved`. A successful payment confirms the order. Insufficient stock rejects it. A declined payment starts compensation with `ReleaseInventory`; only `InventoryReleased` cancels the order.

The order row, saga state, transition history, inbox disposition and outgoing command or terminal event are written in one PostgreSQL transaction. The outbox relay publishes after commit. The order ID is the Kafka key and correlation ID. Each outcome must reference the current command through its causation ID. Duplicate IDs are ignored, conflicting IDs are recorded, and stale or unexpected outcomes are retained in the inbox without advancing the order. Invalid envelopes are recorded by topic and offset.

After 30 seconds in `PAYMENT_PENDING`, the reconciler queries `GET /payments/{orderId}` and checks the amount and currency. A definitive result advances the saga. Missing, unavailable or pending results leave the order pending and schedule another check. A compensation without a release outcome remains `COMPENSATING`. Failed outbox publications and persistent consumer errors require operator investigation. No timeout automatically cancels an ambiguous payment.

## Local demonstration

Start the stack with `docker compose up -d --build`. If Kafka port 9092 is occupied, set `$env:KAFKA_HOST_PORT='19092'` before starting. Submit an order to `POST /orders` and poll `GET /orders/{id}`. The default payment scenario is `APPROVE`.

If port 8080 is unavailable, set `$env:ORDER_HOST_PORT='18080'` before starting and use `-BaseUrl http://localhost:18080` with the test script.

With the stack running, use `./scripts/test-saga.ps1` in PowerShell to submit and poll an order. Use `./scripts/test-saga.ps1 -Sku UNKNOWN_SKU -ExpectedStatus REJECTED` for insufficient stock. For the decline scenario below, run `./scripts/test-saga.ps1 -ExpectedStatus CANCELLED`.

For a declined payment, set `$env:SAGA_PAYMENT_SCENARIO='DECLINE'` and run `docker compose up -d --force-recreate order-service`. Submit a new order with a new idempotency key and available stock. The expected terminal status is `CANCELLED`. Set the variable to `TRANSIENT_ONCE` and recreate the order service for a delayed approval. Restore `APPROVE` afterwards. The setting applies to new payment commands in this local demo.

An unknown SKU or insufficient stock results in `REJECTED`. Inspect `saga_transitions`, `saga_inbox`, `event_outbox`, `order_sagas` and `notification_deliveries` in the orders database to investigate progress. Notification delivery is simulated and recorded once per order. It does not send email.
