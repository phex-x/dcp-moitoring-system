package com.bank.dcp.monitoring.kafka;

import com.bank.dcp.monitoring.collector.CollectorSyncService;
import com.bank.dcp.monitoring.common.enums.MeasurementQualityStatus;
import com.bank.dcp.monitoring.measurement.dto.*;
import com.bank.dcp.monitoring.measurement.service.MeasurementService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties="dcp.events.enabled=false")
@Testcontainers
class MeasurementOutboxIntegrationTest {
    @Container static PostgreSQLContainer<?> db=new PostgreSQLContainer<>("postgres:17-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",db::getJdbcUrl);r.add("spring.datasource.username",db::getUsername);r.add("spring.datasource.password",db::getPassword);
    }
    @MockitoBean JwtDecoder decoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeasurementService measurements;
    @Autowired CollectorSyncService collector;
    @Autowired ObjectMapper json;
    UUID source,server;
    @BeforeEach void fixture(){
        jdbc.execute("truncate data_centers cascade");jdbc.execute("truncate outbox_events,measurement_import_keys");
        UUID dc=UUID.randomUUID(),rack=UUID.randomUUID();source=UUID.randomUUID();server=UUID.randomUUID();
        jdbc.update("insert into data_centers(id,code,name,status,created_at,updated_at) values (?,'DC','DC','ACTIVE',now(),now())",dc);
        jdbc.update("insert into racks(id,data_center_id,code,name,status,created_at,updated_at) values (?,?,'R','R','ACTIVE',now(),now())",rack,dc);
        jdbc.update("insert into servers(id,rack_id,hostname,asset_tag,status,created_at,updated_at) values (?,?,'S','S','ACTIVE',now(),now())",server,rack);
        jdbc.update("insert into measurement_sources(id,data_center_id,name,type,status) values (?,?,'SRC','SIMULATOR','ACTIVE')",source,dc);
    }
    private EnergyMeasurementRequest request(){return EnergyMeasurementRequest.builder().serverId(server).sourceId(source)
            .measuredAt(Instant.parse("2026-01-01T00:00:00Z")).powerW(new BigDecimal("12.345"))
            .energyIntervalKwh(new BigDecimal("0.000123")).qualityStatus(MeasurementQualityStatus.VALID).build();}
    private long count(String table){return jdbc.queryForObject("select count(*) from "+table,Long.class);}

    @Test void disabledTransportStillCapturesSingleBulkAndCollectorWithoutReplayDuplicates() throws Exception {
        var first=measurements.create(request(),"operator","single");
        assertThat(measurements.create(request(),"operator","single")).isEqualTo(first);
        var bulk=new MeasurementBulkRequest(List.of(request(),request()));
        measurements.createBulk(bulk,"operator","bulk");measurements.createBulk(bulk,"operator","bulk");
        collector.synchronize(source,null,false);
        assertThat(count("energy_measurements")).isEqualTo(4);
        assertThat(count("outbox_events")).isEqualTo(4);
        var rows=jdbc.queryForList("select id,payload::text as payload,status from outbox_events");
        for(var row:rows){
            var envelope=json.readTree(row.get("payload").toString());
            assertThat(envelope.path("eventId").asText()).isEqualTo(row.get("id").toString());
            assertThat(envelope.path("eventType").asText()).isEqualTo(MeasurementEventOutbox.TOPIC);
            assertThat(envelope.at("/payload/serverId").asText()).isEqualTo(server.toString());
            assertThat(envelope.at("/payload/measurementId").asText()).isNotBlank();
            assertThat(row.get("status")).isEqualTo("PENDING");
        }
    }
    @Test void outboxFailureRollsBackMeasurementAndReplayKey(){
        jdbc.execute("alter table outbox_events add constraint outbox_test_reject check(false) not valid");
        try{
            assertThatThrownBy(()->measurements.create(request(),"operator","rollback-single")).isInstanceOf(RuntimeException.class);
            assertThat(count("energy_measurements")).isZero();assertThat(count("measurement_import_keys")).isZero();assertThat(count("outbox_events")).isZero();
        }finally{jdbc.execute("alter table outbox_events drop constraint outbox_test_reject");}
    }
    @Test void outboxFailureRollsBackEntireBulk(){
        jdbc.execute("alter table outbox_events add constraint outbox_test_reject check(false) not valid");
        try{
            assertThatThrownBy(()->measurements.createBulk(new MeasurementBulkRequest(List.of(request(),request())),"operator","rollback-bulk")).isInstanceOf(RuntimeException.class);
            assertThat(count("energy_measurements")).isZero();assertThat(count("measurement_import_keys")).isZero();assertThat(count("outbox_events")).isZero();
        }finally{jdbc.execute("alter table outbox_events drop constraint outbox_test_reject");}
    }
    @Test void failedCollectorOutboxDoesNotLeaveMeasurementsOrSuccessfulJob(){
        jdbc.execute("alter table outbox_events add constraint outbox_test_reject check(false) not valid");
        try{
            assertThatThrownBy(()->collector.synchronize(source,null,false)).isInstanceOf(RuntimeException.class);
            assertThat(count("energy_measurements")).isZero();assertThat(count("outbox_events")).isZero();
            assertThat(jdbc.queryForObject("select count(*) from collector_jobs where status='SUCCEEDED'",Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from collector_jobs where status='FAILED'",Long.class)).isEqualTo(1);
        }finally{jdbc.execute("alter table outbox_events drop constraint outbox_test_reject");}
    }
}
