package com.bank.dcp.ecology.acceptance;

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
import static org.assertj.core.api.Assertions.*;

/** Проверка сохранения существующего каталога при upgrade/rollback аналитики. */
@Testcontainers
class AnalysisMigrationAcceptanceTest {
    @Container static final PostgreSQLContainer<?> DATABASE=new PostgreSQLContainer<>("postgres:17-alpine");
    @Test void upgradesExistingCatalogRollsBackAnalysisOnlyAndReapplies() throws Exception {
        JdbcTemplate jdbc=new JdbcTemplate(new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword()));
        try(var lb=migrations()){lb.update(1,new Contexts(),new LabelExpression());}
        UUID source=UUID.randomUUID(),object=UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,status,created_at,updated_at) values (?,'retained source','OTHER','ACTIVE',now(),now())",source);
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,size_bytes,discovered_at,updated_at,status) values (?,?,'retained','retained object','CSV',42,now(),now(),'ACTIVE')",object,source);
        try(var lb=migrations()){lb.update(new Contexts(),new LabelExpression());}
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog",Long.class)).isEqualTo(3);
        UUID run=UUID.randomUUID(),metric=UUID.randomUUID();
        jdbc.update("insert into analysis_runs(id,source_id,created_at,document) values (?,?,now(),'{}')",run,source);
        jdbc.update("insert into ecology_metric_snapshots(id,analysis_run_id,source_id,created_at,document) values (?,?,?,now(),'{}')",metric,run,source);
        jdbc.update("insert into ecology_indexes(id,snapshot_id,document) values (?,?,'{}')",UUID.randomUUID(),metric);
        jdbc.update("insert into recommendations(id,snapshot_id,object_id,status,created_at,document) values (?,?,?,'OPEN',now(),'{}')",UUID.randomUUID(),metric,object);
        try(var lb=migrations()){lb.rollback(2,new Contexts(),new LabelExpression());}
        for(String table:new String[]{"analysis_runs","quality_profiles","ecology_metric_snapshots","ecology_indexes","recommendations","storage_cost_profiles","energy_factors"})
            assertThat(jdbc.queryForObject("select to_regclass(?) is null",Boolean.class,table)).as(table).isTrue();
        assertThat(jdbc.queryForObject("select name from data_sources where id=?",String.class,source)).isEqualTo("retained source");
        assertThat(jdbc.queryForObject("select size_bytes from data_objects where id=?",Long.class,object)).isEqualTo(42);
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog",Long.class)).isEqualTo(1);
        try(var lb=migrations()){lb.update(new Contexts(),new LabelExpression());}
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog",Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from analysis_runs",Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from data_objects where id=?",Long.class,object)).isEqualTo(1);
    }
    private Liquibase migrations() throws Exception {
        return new Liquibase("db/changelog/db.changelog-master.yaml",new ClassLoaderResourceAccessor(),
                new JdbcConnection(DriverManager.getConnection(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword())));
    }
}
