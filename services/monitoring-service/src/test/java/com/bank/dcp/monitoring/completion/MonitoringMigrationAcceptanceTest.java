package com.bank.dcp.monitoring.completion;

import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class MonitoringMigrationAcceptanceTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");

    @Test
    void upgradesExistingSchemaAndRollsBackOnlyNewChangesWithoutDeletingMeasurements() throws Exception {
        try (var migrations = migrations()) {
            migrations.update(1, new Contexts(), new LabelExpression());
        }
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
        UUID dc = UUID.randomUUID(), rack = UUID.randomUUID(), server = UUID.randomUUID(), source = UUID.randomUUID();
        jdbc.update("insert into data_centers(id,code,name,status,created_at,updated_at) values (?,'DC','DC','ACTIVE',now(),now())", dc);
        jdbc.update("insert into racks(id,data_center_id,code,name,status,created_at,updated_at) values (?,?,'R','R','ACTIVE',now(),now())", rack, dc);
        jdbc.update("insert into servers(id,rack_id,hostname,asset_tag,status,created_at,updated_at) values (?,?,'S','S','ACTIVE',now(),now())", server, rack);
        jdbc.update("insert into measurement_sources(id,data_center_id,name,type,status) values (?,?,'source','SIMULATOR','ACTIVE')", source, dc);
        jdbc.update("insert into energy_measurements(id,server_id,source_id,measured_at,power_w,quality_status,created_at) values (?,?,?,now(),100,'VALID',now())", UUID.randomUUID(), server, source);
        try (var migrations = migrations()) {
            migrations.update(new Contexts(), new LabelExpression());
        }
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select last_attempt_at is null from measurement_sources", Boolean.class)).isTrue();
        jdbc.update("insert into measurement_import_keys(subject,operation,idempotency_key,request_hash,response_json,created_at) values ('subject','SINGLE','key',?, '{}', now())", "a".repeat(64));
        try (var migrations = migrations()) {
            migrations.rollback(2, new Contexts(), new LabelExpression());
        }
        assertThat(jdbc.queryForObject("select count(*) from energy_measurements", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select to_regclass('measurement_import_keys') is null", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_name='measurement_sources' and column_name='last_attempt_at'", Long.class)).isZero();
        try (var migrations = migrations()) {
            migrations.update(new Contexts(), new LabelExpression());
        }
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from measurement_import_keys", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from energy_measurements", Long.class)).isEqualTo(1);
    }

    private Liquibase migrations() throws Exception {
        return new Liquibase("db/changelog/db.changelog-master.yaml", new ClassLoaderResourceAccessor(),
                new JdbcConnection(DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())));
    }
}
