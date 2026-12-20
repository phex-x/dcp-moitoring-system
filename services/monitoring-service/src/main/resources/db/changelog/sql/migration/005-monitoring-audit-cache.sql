CREATE TABLE audit_events (
    id uuid PRIMARY KEY,
    actor_user_id uuid NOT NULL,
    action varchar(64) NOT NULL,
    resource_type varchar(64) NOT NULL,
    resource_id uuid,
    before_state jsonb,
    after_state jsonb,
    ip inet,
    trace_id varchar(128) NOT NULL,
    occurred_at timestamptz NOT NULL
);
CREATE INDEX idx_audit_events_time ON audit_events(occurred_at DESC, id);
CREATE INDEX idx_audit_events_resource ON audit_events(resource_type, resource_id, occurred_at);
CREATE TABLE dashboard_cache_version (singleton boolean PRIMARY KEY CHECK (singleton), version uuid NOT NULL);
INSERT INTO dashboard_cache_version VALUES (true, gen_random_uuid());
CREATE FUNCTION bump_dashboard_cache_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE dashboard_cache_version SET version = gen_random_uuid();
    RETURN NULL;
END;
$$;
CREATE TRIGGER dashboard_measurements_version AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON energy_measurements FOR EACH STATEMENT EXECUTE FUNCTION bump_dashboard_cache_version();
CREATE TRIGGER dashboard_centers_version AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON data_centers FOR EACH STATEMENT EXECUTE FUNCTION bump_dashboard_cache_version();
CREATE TRIGGER dashboard_racks_version AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON racks FOR EACH STATEMENT EXECUTE FUNCTION bump_dashboard_cache_version();
CREATE TRIGGER dashboard_servers_version AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON servers FOR EACH STATEMENT EXECUTE FUNCTION bump_dashboard_cache_version();
CREATE INDEX idx_measurements_collector_replay ON energy_measurements(source_id, server_id, measured_at);
