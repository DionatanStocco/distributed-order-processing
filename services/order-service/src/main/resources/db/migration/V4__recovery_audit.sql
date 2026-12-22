CREATE TABLE recovery_replay_audit (
    replay_id UUID PRIMARY KEY,
    source_topic VARCHAR(120) NOT NULL,
    dlt_partition INTEGER NOT NULL,
    dlt_offset BIGINT NOT NULL,
    event_id UUID NOT NULL,
    operator_name VARCHAR(100) NOT NULL,
    reason VARCHAR(300) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PREPARED','SENT','UNCERTAIN')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (source_topic, dlt_partition, dlt_offset)
);

CREATE TABLE recovery_incidents (
    order_id UUID NOT NULL REFERENCES orders(id),
    kind VARCHAR(40) NOT NULL,
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at TIMESTAMPTZ,
    PRIMARY KEY (order_id, kind)
);

CREATE TABLE outbox_recovery_audit (
    recovery_id BIGSERIAL PRIMARY KEY,
    event_id UUID NOT NULL,
    previous_failures INTEGER NOT NULL,
    operator_name VARCHAR(100) NOT NULL,
    reason VARCHAR(300) NOT NULL,
    recovered_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
