CREATE TABLE stock (
    sku VARCHAR(64) PRIMARY KEY,
    available INTEGER NOT NULL CHECK (available >= 0)
);

CREATE TABLE reservations (
    order_id UUID PRIMARY KEY,
    status VARCHAR(16) NOT NULL CHECK (status IN ('NEW', 'RESERVED', 'REJECTED', 'RELEASED')),
    request_hash CHAR(64),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE reservation_items (
    order_id UUID NOT NULL REFERENCES reservations(order_id),
    sku VARCHAR(64) NOT NULL REFERENCES stock(sku),
    quantity INTEGER NOT NULL CHECK (quantity BETWEEN 1 AND 1000),
    PRIMARY KEY (order_id, sku)
);

CREATE TABLE inventory_inbox (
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

CREATE TABLE inventory_outbox (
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
CREATE INDEX inventory_outbox_pending_idx ON inventory_outbox (available_at, created_at)
    WHERE published_at IS NULL AND failed_at IS NULL;

INSERT INTO stock (sku, available) VALUES ('BOOK_1', 100), ('PEN_1', 50), ('NOTEBOOK_1', 25);
