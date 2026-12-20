DROP INDEX idx_measurements_collector_replay;
DROP TRIGGER dashboard_measurements_version ON energy_measurements;
DROP TRIGGER dashboard_centers_version ON data_centers;
DROP TRIGGER dashboard_racks_version ON racks;
DROP TRIGGER dashboard_servers_version ON servers;
DROP FUNCTION bump_dashboard_cache_version();
DROP TABLE dashboard_cache_version;
DROP TABLE audit_events;
