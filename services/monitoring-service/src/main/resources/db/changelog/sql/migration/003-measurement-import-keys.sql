CREATE TABLE measurement_import_keys (
 subject VARCHAR(255) NOT NULL,
 operation VARCHAR(16) NOT NULL CHECK (operation IN ('SINGLE','BULK')),
 idempotency_key VARCHAR(128) NOT NULL,
 request_hash CHAR(64) NOT NULL,
 response_json JSONB,
 created_at TIMESTAMPTZ NOT NULL,
 PRIMARY KEY (subject, operation, idempotency_key)
);
