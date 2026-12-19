CREATE TABLE ecology_outbox_events (
 id uuid PRIMARY KEY, aggregate_id uuid NOT NULL, event_type varchar(128) NOT NULL,
 payload jsonb NOT NULL CHECK(jsonb_typeof(payload)='object'), created_at timestamptz NOT NULL,
 published_at timestamptz, status varchar(16) NOT NULL CHECK(status IN('PENDING','PUBLISHED','FAILED')),
 attempts integer NOT NULL CHECK(attempts>=0),next_attempt_at timestamptz NOT NULL,last_error varchar(255)
);
CREATE INDEX idx_ecology_outbox_due ON ecology_outbox_events(status,next_attempt_at,created_at,id);
CREATE TABLE event_inbox(event_id uuid PRIMARY KEY,event_type varchar(128) NOT NULL,received_at timestamptz NOT NULL);
CREATE TABLE monitoring_server_latest(server_id uuid PRIMARY KEY,measurement_id uuid NOT NULL,source_id uuid NOT NULL,
 measured_at timestamptz NOT NULL,event_id uuid NOT NULL,payload jsonb NOT NULL CHECK(jsonb_typeof(payload)='object'),updated_at timestamptz NOT NULL);
