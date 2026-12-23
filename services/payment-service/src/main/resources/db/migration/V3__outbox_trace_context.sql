ALTER TABLE payment_operations ADD COLUMN traceparent VARCHAR(55);
ALTER TABLE payment_outbox ADD COLUMN traceparent VARCHAR(55);
