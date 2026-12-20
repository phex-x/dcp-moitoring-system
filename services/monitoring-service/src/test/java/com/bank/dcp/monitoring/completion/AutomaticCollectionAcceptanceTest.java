package com.bank.dcp.monitoring.completion;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = {
        "monitoring.collector.scheduling.enabled=true",
        "monitoring.collector.scheduling.fixed-delay-ms=50"
})
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AutomaticCollectionAcceptanceTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @MockitoBean JwtDecoder decoder;
    @Autowired JdbcTemplate jdbc;

    @Test
    void enabledScheduleCollectsWithoutHttpOrManualInvocationAndRespectsPersistedInterval() {
        UUID dc = UUID.randomUUID(), rack = UUID.randomUUID(), server = UUID.randomUUID();
        UUID source = UUID.randomUUID(), inactive = UUID.randomUUID(), unsupported = UUID.randomUUID();
        jdbc.update("insert into data_centers(id,code,name,status,created_at,updated_at) values (?,'DC','DC','ACTIVE',now(),now())", dc);
        jdbc.update("insert into racks(id,data_center_id,code,name,status,created_at,updated_at) values (?,?,'R','R','ACTIVE',now(),now())", rack, dc);
        jdbc.update("insert into servers(id,rack_id,hostname,asset_tag,status,created_at,updated_at) values (?,?,'S','S','ACTIVE',now(),now())", server, rack);
        jdbc.update("insert into measurement_sources(id,data_center_id,name,type,status,poll_interval_sec) values (?,?,'inactive','SIMULATOR','INACTIVE',3600)", inactive, dc);
        jdbc.update("insert into measurement_sources(id,data_center_id,name,type,status,poll_interval_sec) values (?,?,'unsupported','HTTP_API','ACTIVE',3600)", unsupported, dc);
        jdbc.update("insert into measurement_sources(id,data_center_id,name,type,status,poll_interval_sec) values (?,?,'live','SIMULATOR','ACTIVE',3600)", source, dc);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject("select count(*) from collector_jobs where source_id=? and status='SUCCEEDED'", Long.class, source)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from energy_measurements where source_id=?", Long.class, source)).isEqualTo(1);
        });
        await().during(Duration.ofMillis(250)).atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject("select count(*) from collector_jobs", Long.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from collector_jobs where source_id=? and status='FAILED'", Long.class, unsupported)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select last_attempt_at is not null from measurement_sources where id=?", Boolean.class, source)).isTrue();
        });
    }
}
