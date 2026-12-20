package com.bank.dcp.monitoring.completion;

import com.bank.dcp.monitoring.collector.CollectorSyncService;
import com.bank.dcp.monitoring.collector.dto.CollectorSyncRequest;
import com.bank.dcp.monitoring.common.enums.CollectorJobStatus;
import com.bank.dcp.monitoring.dashboard.DashboardService;
import com.bank.dcp.monitoring.source.service.MeasurementSourceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest(properties = {"dcp-backend.cache-enabled=true", "dcp-backend.prometheus-enabled=true"})
@AutoConfigureMockMvc
@AutoConfigureObservability
class BackendCompletionIntegrationTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);
    private static final UUID ACTOR = UUID.randomUUID();
    private static final AtomicReference<String> HTTP_BODY = new AtomicReference<>("[]");
    private static final Path CSV_ROOT;
    private static final HttpServer HTTP;
    private static final String HTTP_URI;

    static {
        try {
            CSV_ROOT = Files.createTempDirectory("dcp-telemetry-csv-");
            HTTP = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            HTTP.createContext("/metrics", exchange -> {
                byte[] body = HTTP_BODY.get().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (var stream = exchange.getResponseBody()) { stream.write(body); }
            });
            HTTP.start();
            HTTP_URI = "http://127.0.0.1:" + HTTP.getAddress().getPort() + "/metrics";
        } catch (Exception exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("monitoring.collector.csv-root", CSV_ROOT::toString);
        registry.add("monitoring.collector.http-endpoints", () -> HTTP_URI);
        registry.add("monitoring.collector.postgres.demo.url", DATABASE::getJdbcUrl);
        registry.add("monitoring.collector.postgres.demo.username", DATABASE::getUsername);
        registry.add("monitoring.collector.postgres.demo.password", DATABASE::getPassword);
    }

    @AfterAll static void closeHttp() { HTTP.stop(0); }
    @Autowired JdbcTemplate jdbc;
    @Autowired CollectorSyncService sync;
    @Autowired MeasurementSourceService sources;
    @Autowired DashboardService dashboard;
    @Autowired StringRedisTemplate redis;
    @Autowired MockMvc mvc;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired com.bank.dcp.monitoring.datacenter.service.DataCenterService dataCenters;
    @Autowired ObjectMapper json;
    @MockitoBean JwtDecoder decoder;

    @BeforeEach void authorize() {
        when(decoder.decode(anyString())).thenAnswer(call -> {
            String role = call.getArgument(0);
            return Jwt.withTokenValue(role).header("alg", "RS256").subject(ACTOR.toString())
                    .claim("roles", List.of(role)).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(120)).build();
        });
    }

    @Test void importsAllExternalConnectorsAndReplaysWithoutDuplicates() throws Exception {
        UUID center = UUID.randomUUID(), rack = UUID.randomUUID(), server = UUID.randomUUID();
        jdbc.update("INSERT INTO data_centers(id,code,name,status,created_at,updated_at) VALUES (?,?,?,'ACTIVE',now(),now())", center, "collect", "collect");
        jdbc.update("INSERT INTO racks(id,data_center_id,code,name,status,created_at,updated_at) VALUES (?,?,?,'R','ACTIVE',now(),now())", rack, center, "r");
        jdbc.update("INSERT INTO servers(id,rack_id,hostname,asset_tag,status,created_at,updated_at) VALUES (?,?,?,?,'ACTIVE',now(),now())", server, rack, "host", "asset");
        Instant measured = Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        Files.writeString(CSV_ROOT.resolve("demo.csv"),
                "serverId,measuredAt,powerW,energyIntervalKwh,cpuLoadPct,memoryUsagePct,temperatureC,qualityStatus,checksum\n"
                        + server + "," + measured + ",100,1,20,30,40,VALID,\n");
        HTTP_BODY.set(json.writeValueAsString(List.of(java.util.Map.of(
                "serverId", server, "measuredAt", measured, "powerW", 100, "energyIntervalKwh", 1,
                "cpuLoadPct", 20, "memoryUsagePct", 30, "temperatureC", 40, "qualityStatus", "VALID"))));
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS telemetry_measurements(server_id uuid, measured_at timestamptz,
                power_w numeric, energy_interval_kwh numeric, cpu_load_pct numeric, memory_usage_pct numeric,
                temperature_c numeric, quality_status text, checksum text)
                """);
        jdbc.update("INSERT INTO telemetry_measurements VALUES (?,?,100,1,20,30,40,'VALID',null)", server, java.sql.Timestamp.from(measured));

        var connectors = java.util.Map.of("CSV", "demo.csv", "HTTP_API", HTTP_URI, "POSTGRESQL", "demo");
        for (var entry : connectors.entrySet()) {
            UUID source = UUID.randomUUID();
            jdbc.update("INSERT INTO measurement_sources(id,data_center_id,name,type,endpoint,status) VALUES (?,?,?,?,?,'ACTIVE')",
                    source, center, entry.getKey(), entry.getKey(), entry.getValue());
            assertThat(sources.test(source).available()).isTrue();
            assertThat(sync.synchronize(source, new CollectorSyncRequest(1), false).status()).isEqualTo(CollectorJobStatus.SUCCEEDED);
            var replay = sync.synchronize(source, new CollectorSyncRequest(1), false);
            assertThat(replay.status()).isEqualTo(CollectorJobStatus.SUCCEEDED);
            assertThat(replay.recordsSaved()).isZero();
            assertThat(replay.recordsReceived()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM energy_measurements WHERE source_id=?", Long.class, source)).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=?", Long.class, server)).isEqualTo(3);
        var top = dashboard.getTopServers(center, measured.minusSeconds(1), measured.plusSeconds(1), 1);
        assertThat(top).hasSize(1);
        assertThat(top.getFirst().energyKwh()).isEqualByComparingTo("3");
        assertThat(top.getFirst().measurementCount()).isEqualTo(3);

        var cacheKeys = redis.keys("dcp:monitoring:v1:dashboard:*");
        assertThat(cacheKeys).isNotEmpty();
        assertThat(redis.getExpire(cacheKeys.iterator().next())).isBetween(1L, 60L);
        assertThat(dashboard.getTopServers(center, measured.minusSeconds(1), measured.plusSeconds(1), 1))
                .isEqualTo(top);
        // A replay with a different value and a new row must reject the entire batch.
        UUID csvSource = jdbc.queryForObject("SELECT id FROM measurement_sources WHERE data_center_id=? AND type='CSV'", UUID.class, center);
        Files.writeString(CSV_ROOT.resolve("demo.csv"),
                "serverId,measuredAt,powerW,energyIntervalKwh,cpuLoadPct,memoryUsagePct,temperatureC,qualityStatus,checksum\n"
                        + server + "," + measured.plusSeconds(1) + ",100,1,20,30,40,VALID,\n"
                        + server + "," + measured + ",900,1,20,30,40,VALID,\n");
        var conflict = sync.synchronize(csvSource, new CollectorSyncRequest(2), false);
        assertThat(conflict.status()).isEqualTo(CollectorJobStatus.FAILED);
        assertThat(conflict.recordsReceived()).isEqualTo(2);
        assertThat(conflict.recordsSaved()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM energy_measurements WHERE source_id=?", Long.class, csvSource)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=?", Long.class, server)).isEqualTo(3);
        jdbc.update("UPDATE energy_measurements SET energy_interval_kwh=2 WHERE server_id=?", server);
        assertThat(dashboard.getTopServers(center, measured.minusSeconds(1), measured.plusSeconds(1), 1)
                .getFirst().energyKwh()).isEqualByComparingTo("6");
    }

    @Test void dashboardSeriesGroupsRealMeasurementsByHourAndDay() {
        UUID center = UUID.randomUUID(), rack = UUID.randomUUID(), first = UUID.randomUUID(),
                second = UUID.randomUUID(), source = UUID.randomUUID();
        jdbc.update("INSERT INTO data_centers(id,code,name,status,created_at,updated_at) VALUES (?,'series','Series','ACTIVE',now(),now())", center);
        jdbc.update("INSERT INTO racks(id,data_center_id,code,name,status,created_at,updated_at) VALUES (?,?,'series','Series','ACTIVE',now(),now())", rack, center);
        jdbc.update("INSERT INTO servers(id,rack_id,hostname,asset_tag,status,created_at,updated_at) VALUES (?,?,'series-first','series-first','ACTIVE',now(),now())", first, rack);
        jdbc.update("INSERT INTO servers(id,rack_id,hostname,asset_tag,status,created_at,updated_at) VALUES (?,?,'series-second','series-second','ACTIVE',now(),now())", second, rack);
        jdbc.update("INSERT INTO measurement_sources(id,data_center_id,name,type,status) VALUES (?,?,'Series','SIMULATOR','ACTIVE')", source, center);
        insertSeriesMeasurement(first, source, "2026-01-01T10:05:00Z", 100, 1);
        insertSeriesMeasurement(first, source, "2026-01-01T10:25:00Z", 300, 2);
        insertSeriesMeasurement(second, source, "2026-01-01T10:40:00Z", 50, 3);
        insertSeriesMeasurement(first, source, "2026-01-01T11:15:00Z", 200, 4);
        insertSeriesMeasurement(second, source, "2026-01-02T10:15:00Z", 80, 5);

        var from = Instant.parse("2026-01-01T00:00:00Z");
        var to = Instant.parse("2026-01-02T23:59:59Z");
        var hourly = dashboard.getPowerEnergySeries(center, from, to,
                com.bank.dcp.monitoring.dashboard.DashboardInterval.HOUR);
        assertThat(hourly).hasSize(3);
        assertSeriesPoint(hourly.get(0), "2026-01-01T10:00:00Z", "250", "6");
        assertSeriesPoint(hourly.get(1), "2026-01-01T11:00:00Z", "200", "4");
        assertSeriesPoint(hourly.get(2), "2026-01-02T10:00:00Z", "80", "5");

        var daily = dashboard.getPowerEnergySeries(center, from, to,
                com.bank.dcp.monitoring.dashboard.DashboardInterval.DAY);
        assertThat(daily).hasSize(2);
        assertSeriesPoint(daily.get(0), "2026-01-01T00:00:00Z", "250", "10");
        assertSeriesPoint(daily.get(1), "2026-01-02T00:00:00Z", "80", "5");
    }

    private void insertSeriesMeasurement(UUID server, UUID source, String timestamp, int power, int energy) {
        jdbc.update("""
                INSERT INTO energy_measurements(id,server_id,source_id,measured_at,power_w,energy_interval_kwh,quality_status,created_at)
                VALUES (?,?,?,?,?,?,'VALID',now())
                """, UUID.randomUUID(), server, source, java.sql.Timestamp.from(Instant.parse(timestamp)), power, energy);
    }

    private void assertSeriesPoint(com.bank.dcp.monitoring.dashboard.dto.DashboardSeriesPointResponse point,
                                   String timestamp, String power, String energy) {
        assertThat(point.timestamp()).isEqualTo(Instant.parse(timestamp));
        assertThat(point.powerW()).isEqualByComparingTo(power);
        assertThat(point.energyKwh()).isEqualByComparingTo(energy);
    }

    @Test void auditRecordsVerifiedActorBeforeAfterAndDisallowsUnauthorizedReaders() throws Exception {
        String body = mvc.perform(post("/api/v1/data-centers").header("Authorization", "Bearer ADMIN")
                        .header("X-Request-Id", "audit-test")
                        .contentType("application/json").content("""
                                {"code":"audit","name":"original","status":"ACTIVE"}
                                """))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = json.readTree(body).get("id").asText();
        for (int i = 0; i < 2; i++) {
            mvc.perform(patch("/api/v1/data-centers/" + id).header("Authorization", "Bearer ADMIN")
                            .contentType("application/json").content("{\"name\":\"changed\"}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/api/v1/monitoring/audit/events").header("Authorization", "Bearer AUDITOR")
                        .param("resourceId", id))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].actorUserId").value(ACTOR.toString()))
                .andExpect(jsonPath("$.content[0].beforeState.name").value("original"))
                .andExpect(jsonPath("$.content[0].afterState.name").value("changed"))
                .andExpect(jsonPath("$.content[1].traceId").value("audit-test"));
        mvc.perform(get("/api/v1/monitoring/audit/events").header("Authorization", "Bearer STORAGE_ADMIN"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("jvm_memory_used_bytes")));
    }
    @Test void auditAndSubjectChangeRollbackTogether() {
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        UUID id = transaction.execute(status -> {
            var created = dataCenters.create(new com.bank.dcp.monitoring.datacenter.dto.DataCenterRequest(
                    "rollback-audit", "rollback", null, null, null,
                    com.bank.dcp.monitoring.common.enums.InfrastructureStatus.ACTIVE));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id=?", Long.class, created.id())).isEqualTo(1);
            status.setRollbackOnly();
            return created.id();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM data_centers WHERE id=?", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id=?", Long.class, id)).isZero();
    }
}
