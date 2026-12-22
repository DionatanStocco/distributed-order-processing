SELECT event_id, order_id, event_type, failure_count, failed_at
FROM :"outbox_table"
WHERE event_id = :'event_id'::uuid AND failed_at IS NOT NULL AND published_at IS NULL;

\if :execute
BEGIN;
WITH candidate AS (
    SELECT event_id, failure_count FROM :"outbox_table"
    WHERE event_id = :'event_id'::uuid AND failed_at IS NOT NULL AND published_at IS NULL
      AND (lease_until IS NULL OR lease_until <= now())
    FOR UPDATE
), reset AS (
    UPDATE :"outbox_table" o SET failed_at = NULL, failure_count = 0, last_error = NULL,
        available_at = now(), lease_token = NULL, lease_until = NULL
    FROM candidate c WHERE o.event_id = c.event_id
    RETURNING o.event_id
)
INSERT INTO outbox_recovery_audit (event_id, previous_failures, operator_name, reason)
SELECT c.event_id, c.failure_count, :'operator', :'reason'
FROM candidate c JOIN reset r ON r.event_id = c.event_id
RETURNING recovery_id, event_id;
COMMIT;
\endif
