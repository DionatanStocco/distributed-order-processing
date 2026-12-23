ALTER TABLE orders ADD COLUMN demo_payment_scenario VARCHAR(24)
    CHECK (demo_payment_scenario IN ('DECLINE', 'TRANSIENT_ONCE'));
CREATE INDEX saga_transitions_order_sequence_idx ON saga_transitions(order_id, sequence_id);
