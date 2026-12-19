DROP INDEX idx_outbox_events_due;
ALTER TABLE outbox_events DROP COLUMN last_error;
ALTER TABLE outbox_events DROP COLUMN next_attempt_at;
