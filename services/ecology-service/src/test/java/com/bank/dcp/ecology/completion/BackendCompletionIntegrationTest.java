package com.bank.dcp.ecology.completion;

import com.bank.dcp.ecology.EcologyServiceApplication;
import com.bank.dcp.ecology.inventory.InventoryService;
import com.bank.dcp.ecology.retention.RetentionModels.PolicyRequest;
import com.bank.dcp.ecology.retention.RetentionService;
import com.bank.dcp.ecology.scheduling.EcologyScheduler;
import com.bank.dcp.ecology.scoring.ScoringModels.RecalculateRequest;
import com.bank.dcp.ecology.scoring.ScoringService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest(classes = EcologyServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"dcp.cache.enabled=true","dcp.prometheus.enabled=true"})
@AutoConfigureMockMvc
@AutoConfigureObservability
class BackendCompletionIntegrationTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var key = Files.createTempFile("ecology-backend-test-key-", ".pem");
        Files.writeString(key, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(generator.generateKeyPair().getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
        key.toFile().deleteOnExit();
        registry.add("auth.jwt.public-key-location",() -> key.toUri().toString());
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired InventoryService inventory;
    @Autowired ScoringService scoring;
    @Autowired RetentionService retention;
    @Autowired PlatformTransactionManager manager;
    @Autowired StringRedisTemplate redis;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void schedulerRejectsConcurrentCycleAndKeepsApprovalMandatory() throws Exception {
        UUID source = source("demo://default"), actor = UUID.randomUUID();
        UUID policy=UUID.fromString(retention.createPolicy(new PolicyRequest(source,"Scheduled retention",null,30,90,null,true,true),
                actor,null,"policy-test").path("id").asText());
        // Отдельное соединение имитирует уже работающий экземпляр планировщика.
        var scheduler=new EcologyScheduler(dataSource,jdbc,inventory,scoring,retention,manager,actor,Long.MAX_VALUE,1000000);
        try (var connection=dataSource.getConnection();
             var statement=connection.prepareStatement("select pg_advisory_lock(?)")) {
            statement.setLong(1,0x44435045434F4C4FL);
            statement.execute();
            try { scheduler.tick(); }
            finally {
                try(var unlock=connection.prepareStatement("select pg_advisory_unlock(?)")) {
                    unlock.setLong(1,0x44435045434F4C4FL);
                    unlock.execute();
                }
            }
        }
        assertThat(count("inventory_jobs",source)).isZero();
        scheduler.tick();
        scheduler.tick();
        assertThat(count("inventory_jobs",source)).isEqualTo(1);
        assertThat(count("ecology_metric_snapshots",source)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ecology_scheduler_runs where source_id=? and status='SUCCEEDED'",Long.class,source)).isEqualTo(3);
        var pending=retention.actions(source,policy,"PENDING_APPROVAL",0,20);
        assertThat(pending.totalElements()).isGreaterThan(0);
        assertThat(jdbc.queryForObject("select count(*) from inventory_demo_archives where source_id=?",Long.class,source)).isZero();
        UUID approved=UUID.fromString(pending.items().getFirst().path("id").asText());
        retention.approve(approved,actor,null,"approved");
        var nextCycle=new EcologyScheduler(dataSource,jdbc,inventory,scoring,retention,manager,actor,Duration.ofDays(30).toMillis(),1000000);
        nextCycle.tick();
        assertThat(jdbc.queryForObject("select status from retention_actions where id=?",String.class,approved)).isEqualTo("EXECUTED");
        assertThat(retention.actions(source,policy,"PENDING_APPROVAL",0,20).totalElements()).isEqualTo(pending.totalElements()-1);
        jdbc.update("update data_sources set status='INACTIVE' where id=?",source);
    }

    @Test void redisReadsTtlVersionAndDatabaseFallback() throws Exception {
        UUID source=source(null);
        Instant end=Instant.now();
        var request=new RecalculateRequest(source,null,null,end.minus(Duration.ofHours(1)),end,1000000L,null,null,null);
        var first=scoring.recalculate(request);
        var current=scoring.current(source,"metrics");
        assertThat(current.path("id")).isEqualTo(first.path("id"));
        String oldKey="dcp:ecology:v1:metrics:"+source+":"+first.path("id").asText();
        assertThat(redis.getExpire(oldKey,TimeUnit.SECONDS)).isBetween(1L,300L);
        // Проверяем hit: меняем контрольный кэшированный маркер, версия строки БД не меняется.
        var cached=(com.fasterxml.jackson.databind.node.ObjectNode)current.deepCopy();
        cached.put("cacheTestMarker",true);
        redis.opsForValue().set(oldKey,cached.toString(),Duration.ofMinutes(5));
        assertThat(scoring.current(source,"metrics").path("cacheTestMarker").asBoolean()).isTrue();
        var second=scoring.recalculate(request);
        assertThat(scoring.current(source,"metrics").path("id")).isEqualTo(second.path("id"));
        assertThat(scoring.current(source,"metrics").has("cacheTestMarker")).isFalse();
        var index=scoring.current(source,"index");
        assertThat(index.path("snapshotId")).isEqualTo(second.path("id"));
        assertThat(redis.getExpire("dcp:ecology:v1:index:"+source+":"+second.path("id").asText(),TimeUnit.SECONDS)).isBetween(1L,300L);
        // Redis CLIENT PAUSE создаёт реальный timeout, а чтение остаётся доступным из PostgreSQL.
        var result=REDIS.execInContainer("redis-cli","CLIENT","PAUSE","2500","ALL");
        assertThat(result.getExitCode()).isZero();
        assertThat(scoring.current(source,"metrics").path("id")).isEqualTo(second.path("id"));
    }

    @Test void auditAttributesNoopAndRollbackAreTransactional() throws Exception {
        UUID actor=UUID.randomUUID();
        var auth=jwt().jwt(j->j.subject(actor.toString())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
        var response=mvc.perform(post("/api/v1/ecology/sources").with(auth)
                .header("X-Request-Id","catalog-audit-test").contentType("application/json")
                .content("{\"name\":\"Audit fixture\",\"type\":\"OTHER\"}"))
                .andExpect(status().isCreated()).andExpect(header().string("X-Request-Id","catalog-audit-test"))
                .andReturn().getResponse();
        UUID source=UUID.fromString(json.readTree(response.getContentAsString()).path("id").asText());
        var path="/api/v1/ecology/sources/"+source;
        mvc.perform(patch(path).with(auth).contentType("application/json").content("{\"name\":\"Audit fixture\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from audit_events where resource_id=?",Long.class,source)).isEqualTo(1);
        mvc.perform(patch(path).with(auth).contentType("application/json").content("{\"name\":\"Changed\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/ecology/audit/events").with(auth).param("resourceId",source.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].actorUserId").value(actor.toString()))
                .andExpect(jsonPath("$.items[0].beforeState.name").value("Audit fixture"))
                .andExpect(jsonPath("$.items[0].afterState.name").value("Changed"))
                .andExpect(jsonPath("$.items[1].traceId").value("catalog-audit-test"));
        jdbc.execute("alter table audit_events add constraint reject_catalog_update check(action <> 'DATA_SOURCE_UPDATED') not valid");
        try {
            mvc.perform(patch(path).with(auth).contentType("application/json").content("{\"name\":\"Rollback\"}"))
                    .andExpect(status().isConflict());
            assertThat(jdbc.queryForObject("select name from data_sources where id=?",String.class,source)).isEqualTo("Changed");
            assertThat(jdbc.queryForObject("select count(*) from audit_events where resource_id=?",Long.class,source)).isEqualTo(2);
        } finally { jdbc.execute("alter table audit_events drop constraint reject_catalog_update"); }
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("jvm_memory_used_bytes")));
        mvc.perform(get("/api/v1/ecology/sources")).andExpect(status().isUnauthorized())
                .andExpect(result->assertThat(result.getResponse().getHeader("X-Request-Id"))
                        .isEqualTo(json.readTree(result.getResponse().getContentAsString()).path("traceId").asText()));
    }

    private UUID source(String externalRef) {
        UUID id=UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,status,external_ref,created_at,updated_at) values(?,'backend-test','OTHER','ACTIVE',?,now(),now())",id,externalRef);
        return id;
    }

    private long count(String table,UUID source) {
        return jdbc.queryForObject("select count(*) from "+table+" where source_id=?",Long.class,source);
    }
}
