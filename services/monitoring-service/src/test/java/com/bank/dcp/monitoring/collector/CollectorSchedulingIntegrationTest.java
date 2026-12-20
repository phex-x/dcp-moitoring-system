package com.bank.dcp.monitoring.collector;

import com.bank.dcp.monitoring.common.exception.ResourceConflictException;
import com.bank.dcp.monitoring.source.repository.MeasurementSourceRepository;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties="monitoring.collector.scheduling.enabled=false")
@Testcontainers
class CollectorSchedulingIntegrationTest {
    @Container static PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:17-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",db::getJdbcUrl);r.add("spring.datasource.username",db::getUsername);r.add("spring.datasource.password",db::getPassword);
    }
    @MockitoBean JwtDecoder decoder;
    @MockitoBean TelemetryCollector collector;
    @Autowired CollectorSyncService sync;
    @Autowired com.bank.dcp.monitoring.source.service.MeasurementSourceService sourceService;
    @Autowired MeasurementSourceRepository sources;
    @Autowired JdbcTemplate jdbc;
    UUID source;
    @BeforeEach void seed() {
        jdbc.execute("TRUNCATE data_centers CASCADE");
        UUID dc=UUID.randomUUID();source=UUID.randomUUID();
        jdbc.update("INSERT INTO data_centers(id,code,name,status,created_at,updated_at) VALUES (?,?,?,'ACTIVE',now(),now())",dc,"dc","DC");
        jdbc.update("INSERT INTO measurement_sources(id,name,type,status,data_center_id,poll_interval_sec) VALUES (?,?,'SIMULATOR','ACTIVE',?,60)",source,"source",dc);
        doReturn(List.of()).when(collector).collect(any(),anyInt());
    }
    @Test void dueStateSurvivesSuccessAndFailureAndUnavailableRecovers() {
        assertThat(sources.findDue(java.time.Instant.now(),100)).contains(source);
        sync.synchronize(source,null,true);
        assertThat(sources.findDue(java.time.Instant.now(),100)).doesNotContain(source);
        assertThat(jdbc.queryForObject("select status from collector_jobs",String.class)).isEqualTo("SUCCEEDED");
        jdbc.update("update measurement_sources set last_attempt_at=now()-interval '61 seconds'");
        when(collector.collect(any(),anyInt())).thenThrow(new IllegalStateException("secret"));
        sync.synchronize(source,null,true);
        assertThat(jdbc.queryForObject("select status from measurement_sources",String.class)).isEqualTo("UNAVAILABLE");
        assertThat(sources.findDue(java.time.Instant.now(),100)).isEmpty();
        jdbc.update("update measurement_sources set last_attempt_at=now()-interval '61 seconds'");
        doReturn(List.of()).when(collector).collect(any(),anyInt());
        sync.synchronize(source,null,true);
        assertThat(jdbc.queryForObject("select status from measurement_sources",String.class)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from collector_jobs where status='RUNNING'",Integer.class)).isZero();
    }
    @Test void persistenceRollbackRecordsFailureAndReleasesGuard() {
        when(collector.collect(any(),anyInt())).thenReturn(List.of(
                com.bank.dcp.monitoring.measurement.entity.EnergyMeasurement.builder().build()));
        assertThatThrownBy(()->sync.synchronize(source,null,false)).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("select count(*) from energy_measurements",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select status from collector_jobs",String.class)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("select records_saved from collector_jobs",Long.class)).isZero();
        assertThat(sources.findDue(java.time.Instant.now(),100)).isEmpty();
        doReturn(List.of()).when(collector).collect(any(),anyInt());
        jdbc.update("update measurement_sources set last_attempt_at=now()-interval '61 seconds'");
        sync.synchronize(source,null,true);
        assertThat(jdbc.queryForObject("select count(*) from collector_jobs",Integer.class)).isEqualTo(2);
    }
    @Test void inactiveSourcesSkippedAndExternalSourcesCollected() {
        jdbc.update("update measurement_sources set status='INACTIVE'");
        assertThat(sync.synchronize(source,null,true)).isNull();
        assertThat(sources.findDue(java.time.Instant.now(),100)).isEmpty();
        jdbc.update("update measurement_sources set status='ACTIVE', type='HTTP_API'");
        assertThat(sources.findDue(java.time.Instant.now(),100)).contains(source);
        assertThat(sync.synchronize(source,null,true)).isNotNull();
        assertThat(sources.findDue(java.time.Instant.now(),100)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from collector_jobs",Integer.class)).isEqualTo(1);
        verify(collector).collect(any(),anyInt());
    }
    @Test void explicitDeactivationWaitsForRunningSyncAndRemainsInactive() throws Exception {
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),deactivating=new CountDownLatch(1);
        when(collector.collect(any(),anyInt())).thenAnswer(i->{entered.countDown();assertThat(release.await(10,TimeUnit.SECONDS)).isTrue();return List.of();});
        try(var executor=Executors.newFixedThreadPool(2)) {
            var running=executor.submit(()->sync.synchronize(source,null,false));
            assertThat(entered.await(10,TimeUnit.SECONDS)).isTrue();
            var deactivate=executor.submit(()->{deactivating.countDown();sourceService.deactivate(source);});
            try {
                assertThat(deactivating.await(10,TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(()->deactivate.get(150,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {release.countDown();}
            running.get(10,TimeUnit.SECONDS);deactivate.get(10,TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("select status from measurement_sources",String.class)).isEqualTo("INACTIVE");
        assertThat(sync.synchronize(source,null,true)).isNull();
    }
    @Test void concurrentManualCannotEnterAndLockReleasesAfterCompletion() throws Exception {
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        when(collector.collect(any(),anyInt())).thenAnswer(i->{entered.countDown();assertThat(release.await(10,TimeUnit.SECONDS)).isTrue();return List.of();});
        try(var executor=Executors.newSingleThreadExecutor()) {
            var running=executor.submit(()->sync.synchronize(source,null,false));
            try {
                assertThat(entered.await(10,TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(()->sync.synchronize(source,null,false)).isInstanceOf(ResourceConflictException.class);
                assertThat(sync.synchronize(source,null,true)).isNull();
            } finally {release.countDown();}
            running.get(10,TimeUnit.SECONDS);
        }
        doReturn(List.of()).when(collector).collect(any(),anyInt());
        sync.synchronize(source,null,false);
        assertThat(jdbc.queryForObject("select count(*) from collector_jobs",Integer.class)).isEqualTo(2);
    }
}
