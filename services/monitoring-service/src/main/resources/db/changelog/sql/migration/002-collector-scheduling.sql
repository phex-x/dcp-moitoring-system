ALTER TABLE measurement_sources ADD COLUMN last_attempt_at TIMESTAMPTZ;
CREATE INDEX idx_measurement_sources_due ON measurement_sources (last_attempt_at, id) WHERE type = 'SIMULATOR' AND status IN ('ACTIVE','UNAVAILABLE');
