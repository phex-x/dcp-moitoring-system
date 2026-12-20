ALTER TABLE outbox_events ADD COLUMN next_attempt_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE outbox_events ADD COLUMN last_error varchar(255);
CREATE INDEX idx_outbox_events_due ON outbox_events(status,next_attempt_at,created_at,id);
