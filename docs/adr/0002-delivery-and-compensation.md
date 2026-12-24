# ADR 0002: At-least-once delivery and compensation

## Status

Accepted.

## Context

An order crosses service and database boundaries. A broker acknowledgement or a payment response can be lost after the receiving service has committed its work.

## Decision

Commit business state and an outbox record in the same local transaction. Publish after commit and mark the record sent only after broker acknowledgement. Consumers record event IDs with their business changes and enforce domain uniqueness. The order service persists Saga transitions and requests inventory release after a declined payment.

## Consequences

A crash between publication and marking the record sent can cause duplicate delivery. Inbox records and idempotent domain operations protect against repeated effects. There is no global transaction or exactly-once delivery guarantee.

Cancellation waits for the inventory release outcome. An ambiguous payment is reconciled against the payment service. A missing outcome or failed compensation can remain pending and require investigation. See [Saga operations](../saga.md), [Outbox operations](../outbox.md) and the [recovery runbook](../failure-recovery.md).
