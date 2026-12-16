package com.bank.dcp.ecology.persistence;

import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class CatalogMigrationTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));

    @BeforeEach
    void applyMigration() throws Exception {
        try (var migrations = migrations()) { migrations.update(new Contexts(), new LabelExpression()); }
    }

    @Test
    void appliesRollsBackAndReappliesOnlyCatalogSchema() throws Exception {
        jdbc.execute("create table independent_data (value text not null)");
        jdbc.update("insert into independent_data values ('must survive')");
        UUID source = insertSource();
        insertObject(source, "before-rollback");

        try (var migrations = migrations()) { migrations.rollback(1, new Contexts(), new LabelExpression()); }
        assertThat(jdbc.queryForObject("select to_regclass('data_objects') is null", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("select to_regclass('data_sources') is null", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("select value from independent_data", String.class)).isEqualTo("must survive");
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog", Long.class)).isZero();

        try (var migrations = migrations()) { migrations.update(new Contexts(), new LabelExpression()); }
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from data_objects", Long.class)).isZero();
        UUID newSource = insertSource();
        insertObject(newSource, "after-reapply");
        assertThat(jdbc.queryForObject("select count(*) from data_objects", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select value from independent_data", String.class)).isEqualTo("must survive");
    }

    @Test
    void constraintsRetainSoftDeletedIdentityAndRejectInvalidDataWithoutCascading() {
        UUID source = insertSource();
        UUID parent = insertObject(source, "parent");
        UUID child = insertObject(source, "child");
        jdbc.update("update data_objects set parent_object_id=? where id=?", parent, child);
        jdbc.update("update data_sources set status='INACTIVE' where id=?", source);
        jdbc.update("update data_objects set status='INACTIVE' where id=?", parent);
        assertThat(jdbc.queryForObject("select status from data_objects where id=?", String.class, child)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select parent_object_id from data_objects where id=?", UUID.class, child)).isEqualTo(parent);
        assertThatThrownBy(() -> insertObject(source, "parent")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("delete from data_sources where id=?", source))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("delete from data_objects where id=?", parent))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertObject(UUID.randomUUID(), "missing-source"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update data_objects set parent_object_id=? where id=?", UUID.randomUUID(), child))
                .isInstanceOf(DataIntegrityViolationException.class);
        for (String invalidAssignment : new String[]{"size_bytes=-1", "record_count=-1", "version_no=0",
                "status='DELETED'", "checksum_sha256='xyz'", "metadata='[]'::jsonb", "name=' '", "data_type=''"}) {
            assertThatThrownBy(() -> jdbc.update("update data_objects set " + invalidAssignment + " where id=?", child))
                    .as(invalidAssignment).isInstanceOf(DataIntegrityViolationException.class);
        }
        for (String invalidAssignment : new String[]{"type='CSV'", "status='DELETED'", "name=' '"}) {
            assertThatThrownBy(() -> jdbc.update("update data_sources set " + invalidAssignment + " where id=?", source))
                    .as(invalidAssignment).isInstanceOf(DataIntegrityViolationException.class);
        }
        jdbc.update("update data_objects set metadata='{}'::jsonb,checksum_sha256=?,size_bytes=0,record_count=0,version_no=1 where id=?",
                "a".repeat(64), child);
        assertThat(jdbc.queryForObject("select size_bytes from data_objects where id=?", Long.class, child)).isZero();
    }

    private UUID insertSource() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,status,created_at,updated_at) values (?,'source','DATABASE','ACTIVE',now(),now())", id);
        return id;
    }

    private UUID insertObject(UUID source, String externalId) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,discovered_at,updated_at,status) values (?,?,?,'object','CSV',now(),now(),'ACTIVE')",
                id, source, externalId);
        return id;
    }

    private Liquibase migrations() throws Exception {
        return new Liquibase("db/changelog/db.changelog-master.yaml", new ClassLoaderResourceAccessor(),
                new JdbcConnection(DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())));
    }
}
