ALTER TABLE orders DROP CONSTRAINT orders_status_check;
ALTER TABLE orders ADD CONSTRAINT orders_status_check CHECK (status IN
    ('PENDING','INVENTORY_RESERVED','PAYMENT_PENDING','CONFIRMED','REJECTED','COMPENSATING','CANCELLED'));

CREATE TABLE order_sagas (
    order_id UUID PRIMARY KEY REFERENCES orders(id),
    expected_command_id UUID,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    next_reconcile_at TIMESTAMPTZ
);
CREATE TABLE saga_inbox (
    event_id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    fingerprint TEXT NOT NULL,
    disposition VARCHAR(80) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE saga_conflicts (
    event_id UUID NOT NULL,
    fingerprint TEXT NOT NULL,
    PRIMARY KEY (event_id, fingerprint)
);
CREATE TABLE saga_rejections (
    topic VARCHAR(120) NOT NULL,
    partition_id INTEGER NOT NULL,
    record_offset BIGINT NOT NULL,
    reason VARCHAR(80) NOT NULL,
    PRIMARY KEY (topic, partition_id, record_offset)
);
CREATE TABLE saga_transitions (
    sequence_id BIGSERIAL PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES orders(id),
    from_status VARCHAR(32) NOT NULL,
    to_status VARCHAR(32) NOT NULL,
    cause_event_id UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE notification_deliveries (
    event_id UUID PRIMARY KEY,
    order_id UUID NOT NULL UNIQUE,
    event_type VARCHAR(80) NOT NULL,
    delivered_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
