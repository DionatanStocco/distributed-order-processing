CREATE TABLE orders (
    id UUID PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL UNIQUE,
    request_hash CHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status = 'PENDING'),
    currency CHAR(3) NOT NULL,
    total NUMERIC(24, 2) NOT NULL CHECK (total > 0),
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE order_items (
    order_id UUID NOT NULL REFERENCES orders(id),
    sku VARCHAR(64) NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity BETWEEN 1 AND 1000),
    unit_price NUMERIC(14, 2) NOT NULL CHECK (unit_price > 0),
    PRIMARY KEY (order_id, sku)
);
