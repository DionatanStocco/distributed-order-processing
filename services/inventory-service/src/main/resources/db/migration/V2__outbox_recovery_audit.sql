CREATE TABLE outbox_recovery_audit (
    recovery_id BIGSERIAL PRIMARY KEY,
    event_id UUID NOT NULL,
    previous_failures INTEGER NOT NULL,
    operator_name VARCHAR(100) NOT NULL,
    reason VARCHAR(300) NOT NULL,
    recovered_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
