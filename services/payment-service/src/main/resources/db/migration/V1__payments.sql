CREATE TABLE payment_operations (
    operation_id UUID PRIMARY KEY,
    order_id UUID NOT NULL UNIQUE,
    amount NUMERIC(24, 2) NOT NULL CHECK (amount > 0),
    currency CHAR(3) NOT NULL CHECK (currency IN ('BRL', 'USD', 'EUR')),
    scenario VARCHAR(24) NOT NULL CHECK (scenario IN ('APPROVE', 'DECLINE', 'TRANSIENT_ONCE')),
    request_hash CHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL CHECK (status IN ('APPROVED', 'DECLINED', 'RETRY_PENDING')),
    attempts INTEGER NOT NULL CHECK (attempts BETWEEN 1 AND 2),
    correlation_id UUID NOT NULL,
    command_id UUID NOT NULL,
    next_attempt_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX payment_retry_idx ON payment_operations (next_attempt_at) WHERE status = 'RETRY_PENDING';

CREATE TABLE payment_inbox (
    event_id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    command_hash CHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE rejected_messages (
    topic VARCHAR(120) NOT NULL,
    partition_id INTEGER NOT NULL,
    record_offset BIGINT NOT NULL,
    reason VARCHAR(160) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (topic, partition_id, record_offset)
);
CREATE TABLE payment_outbox (
    event_id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    event_type VARCHAR(80) NOT NULL,
    payload TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    failure_count INTEGER NOT NULL DEFAULT 0,
    lease_token UUID,
    lease_until TIMESTAMPTZ,
    published_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    last_error VARCHAR(160),
    UNIQUE (order_id, event_type)
);
CREATE INDEX payment_outbox_pending_idx ON payment_outbox (available_at, created_at)
    WHERE published_at IS NULL AND failed_at IS NULL;
