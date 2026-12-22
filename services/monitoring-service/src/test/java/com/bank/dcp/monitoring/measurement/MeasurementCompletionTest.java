package com.bank.dcp.monitoring.measurement;

import com.bank.dcp.monitoring.measurement.service.MeasurementService;
import com.bank.dcp.monitoring.measurement.dto.*;
import com.bank.dcp.monitoring.common.enums.MeasurementQualityStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.containers.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class MeasurementCompletionTest {
 @Container static PostgreSQLContainer<?> db=new PostgreSQLContainer<>("postgres:17-alpine");
 @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
  r.add("spring.datasource.url",db::getJdbcUrl);r.add("spring.datasource.username",db::getUsername);r.add("spring.datasource.password",db::getPassword);
 }
 @MockitoBean JwtDecoder decoder;
 @Autowired JdbcTemplate jdbc;
 @Autowired MeasurementService service;
 @Autowired MockMvc mvc;
 @Autowired ObjectMapper json;
 UUID dc,rack,server,source;
 @BeforeEach void setup() {
  when(decoder.decode(anyString())).thenAnswer(i->Jwt.withTokenValue(i.getArgument(0)).header("alg","RS256").subject("tester").claim("roles",List.of(i.getArgument(0,String.class))).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(1000)).build());
  jdbc.execute("TRUNCATE data_centers CASCADE");jdbc.execute("TRUNCATE measurement_import_keys");
  dc=UUID.randomUUID();rack=UUID.randomUUID();server=UUID.randomUUID();source=UUID.randomUUID();
  jdbc.update("INSERT INTO data_centers(id,code,name,status,created_at,updated_at) VALUES (?,'DC','DC','ACTIVE',now(),now())",dc);
  jdbc.update("INSERT INTO racks(id,data_center_id,code,name,status,created_at,updated_at) VALUES (?,?,'R','R','ACTIVE',now(),now())",rack,dc);
  jdbc.update("INSERT INTO servers(id,rack_id,hostname,asset_tag,status,created_at,updated_at) VALUES (?,?,'S','S','ACTIVE',now(),now())",server,rack);
  jdbc.update("INSERT INTO measurement_sources(id,data_center_id,name,type,status) VALUES (?,?,'SRC','SIMULATOR','ACTIVE')",source,dc);
 }
 EnergyMeasurementRequest request(String power) {return EnergyMeasurementRequest.builder().serverId(server).sourceId(source).measuredAt(Instant.parse("2026-01-01T00:00:00Z")).powerW(new BigDecimal(power)).qualityStatus(MeasurementQualityStatus.VALID).build();}
 long count(){return jdbc.queryForObject("select count(*) from energy_measurements",Long.class);}
 @Test void replayIsSemanticAndNamespaceScoped() {
  var first=service.create(request("1.0"),"one","key");
  assertThat(service.create(request("1.00"),"one","key")).isEqualTo(first);
  assertThatThrownBy(()->service.create(request("2"),"one","key")).isInstanceOf(com.bank.dcp.monitoring.common.exception.ResourceConflictException.class);
  service.create(request("1"),"two","key");service.createBulk(new MeasurementBulkRequest(List.of(request("1"))),"one","key");
  assertThat(count()).isEqualTo(3);
 }
 @Test void concurrentReplayCreatesOneMeasurement() throws Exception {
  var barrier=new CyclicBarrier(2);
  try(var pool=Executors.newFixedThreadPool(2)) {
   Callable<EnergyMeasurementResponse> run=()->{barrier.await();return service.create(request("10"),"one","parallel");};
   var a=pool.submit(run);var b=pool.submit(run);
   assertThat(a.get(20,TimeUnit.SECONDS)).isEqualTo(b.get(20,TimeUnit.SECONDS));
  }
  assertThat(count()).isEqualTo(1);
 }
 @Test void concurrentDifferentPayloadConflictsAndBulkOrderMatters() throws Exception {
  var barrier=new CyclicBarrier(2);
  try(var pool=Executors.newFixedThreadPool(2)) {
   var futures=new ArrayList<Future<Object>>();
   for(String power:List.of("10","20")) futures.add(pool.submit(()->{barrier.await();try{return service.create(request(power),"one","conflict");}catch(com.bank.dcp.monitoring.common.exception.ResourceConflictException e){return e;}}));
   var results=List.of(futures.get(0).get(20,TimeUnit.SECONDS),futures.get(1).get(20,TimeUnit.SECONDS));
   assertThat(results.stream().filter(EnergyMeasurementResponse.class::isInstance).count()).isEqualTo(1);
   assertThat(results.stream().filter(com.bank.dcp.monitoring.common.exception.ResourceConflictException.class::isInstance).count()).isEqualTo(1);
  }
  assertThat(count()).isEqualTo(1);
  service.createBulk(new MeasurementBulkRequest(List.of(request("1"),request("2"))),"one","order");
  assertThatThrownBy(()->service.createBulk(new MeasurementBulkRequest(List.of(request("2"),request("1"))),"one","order")).isInstanceOf(com.bank.dcp.monitoring.common.exception.ResourceConflictException.class);
 }
 @Test void bulkRollbackReleasesKeyAndReplayPreservesIds() {
  var missing=EnergyMeasurementRequest.builder().serverId(UUID.randomUUID()).sourceId(source).measuredAt(Instant.parse("2026-01-01T00:00:00Z")).powerW(BigDecimal.ONE).qualityStatus(MeasurementQualityStatus.VALID).build();
  assertThatThrownBy(()->service.createBulk(new MeasurementBulkRequest(List.of(request("10"),missing)),"one","bulk")).isInstanceOf(com.bank.dcp.monitoring.common.exception.ResourceNotFoundException.class);
  assertThat(count()).isZero();assertThat(jdbc.queryForObject("select count(*) from measurement_import_keys",Long.class)).isZero();
  var body=new MeasurementBulkRequest(List.of(request("10"),request("20")));
  var response=service.createBulk(body,"one","bulk");assertThat(service.createBulk(body,"one","bulk")).isEqualTo(response);assertThat(count()).isEqualTo(2);
 }
 @Test void aggregateFiltersBoundariesAndEmptySet() {
  service.create(request("100"));service.create(request("300"));
  jdbc.update("UPDATE energy_measurements SET energy_interval_kwh=0.125 WHERE power_w=100");
  var filter=new MeasurementFilter(Instant.parse("2026-01-01T00:00:00Z"),Instant.parse("2026-01-01T00:00:00Z"),dc,rack,server,source,BigDecimal.ZERO,null,MeasurementQualityStatus.VALID);
  var result=service.aggregate(filter);assertThat(result.count()).isEqualTo(2);assertThat(result.averagePowerW()).isEqualByComparingTo("200.000000");assertThat(result.totalEnergyKwh()).isEqualByComparingTo("0.125000");
  var empty=service.aggregate(new MeasurementFilter(null,null,null,null,UUID.randomUUID(),null,null,null,null));assertThat(empty.count()).isZero();assertThat(empty.averagePowerW()).isNull();
 }
 @Test void httpValidatesHeadersAndProtectsOperations() throws Exception {
  String body=json.writeValueAsString(request("10"));
  mvc.perform(post("/api/v1/measurements").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
  mvc.perform(post("/api/v1/measurements").header("Authorization","Bearer DATA_STEWARD").contentType("application/json").content(body)).andExpect(status().isForbidden());
  for(String key:List.of("", "bad key", "x".repeat(129))) mvc.perform(post("/api/v1/measurements").header("Authorization","Bearer ADMIN").header("Idempotency-Key",key).contentType("application/json").content(body)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  mvc.perform(post("/api/v1/measurements").header("Authorization","Bearer ADMIN").header("Idempotency-Key","a","b").contentType("application/json").content(body)).andExpect(status().isBadRequest());
  String first=mvc.perform(post("/api/v1/measurements").header("Authorization","Bearer ADMIN").header("Idempotency-Key","http").contentType("application/json").content(body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  mvc.perform(post("/api/v1/measurements").header("Authorization","Bearer ADMIN").header("Idempotency-Key","http").contentType("application/json").content(body)).andExpect(status().isCreated()).andExpect(content().json(first));
  mvc.perform(get("/api/v1/measurements/aggregate").header("Authorization","Bearer DATA_STEWARD")).andExpect(status().isOk()).andExpect(jsonPath("$.count").value(1));
 }
 @Test void malformedHttpFiltersAndBodiesReturnTheDocumentedValidationCode() throws Exception {
  for (var entry : Map.of("from", "invalid", "serverId", "invalid", "qualityStatus", "UNKNOWN", "minPower", "-1").entrySet()) {
   mvc.perform(get("/api/v1/measurements/aggregate").header("Authorization", "Bearer ADMIN")
     .param(entry.getKey(), entry.getValue()))
     .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }
  mvc.perform(get("/api/v1/measurements/aggregate").header("Authorization", "Bearer ADMIN")
    .param("from", "2026-01-02T00:00:00Z").param("to", "2026-01-01T00:00:00Z"))
    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  mvc.perform(post("/api/v1/measurements").header("Authorization", "Bearer ADMIN")
    .header("Idempotency-Key", "malformed").contentType("application/json").content("{"))
    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  assertThat(jdbc.queryForObject("select count(*) from measurement_import_keys", Long.class)).isZero();
 }
 @Test void aggregateRoundsRowAverageAndIncludesAllQualitiesUnlessFiltered() {
  service.create(request("1"));service.create(request("1"));var last=service.create(request("2"));
  jdbc.update("update energy_measurements set quality_status='INVALID' where id=?", last.id());
  var all=service.aggregate(new MeasurementFilter(null,null,null,null,null,null,null,null,null));
  assertThat(all.count()).isEqualTo(3);assertThat(all.averagePowerW()).isEqualByComparingTo("1.333333");
  assertThat(all.minPowerW()).isEqualByComparingTo("1");assertThat(all.maxPowerW()).isEqualByComparingTo("2");
  var valid=service.aggregate(new MeasurementFilter(null,null,null,null,null,null,null,null,MeasurementQualityStatus.VALID));
  assertThat(valid.count()).isEqualTo(2);assertThat(valid.averagePowerW()).isEqualByComparingTo("1.000000");
 }
 @Test void measurementPagesKeepStableOrderWhenSortValuesAreEqual() {
  var first=Instant.parse("2026-01-01T00:00:00Z");
  var second=first.plusSeconds(3600);
  UUID one=new UUID(0,1),two=new UUID(0,2),three=new UUID(0,3),four=new UUID(0,4),five=new UUID(0,5);
  String insert="INSERT INTO energy_measurements(id,server_id,source_id,measured_at,power_w,quality_status,created_at) VALUES (?,?,?,?,?,'VALID',now())";
  jdbc.update(insert,three,server,source,java.sql.Timestamp.from(first),10);
  jdbc.update(insert,one,server,source,java.sql.Timestamp.from(first),20);
  jdbc.update(insert,four,server,source,java.sql.Timestamp.from(second),20);
  jdbc.update(insert,two,server,source,java.sql.Timestamp.from(first),20);
  jdbc.update(insert,five,server,source,java.sql.Timestamp.from(second),10);
  var filter=new MeasurementFilter(null,null,null,null,null,null,null,null,null);
  var customSort=Sort.by(Sort.Order.desc("powerW"),Sort.Order.desc("measuredAt"));
  var defaultIds=new ArrayList<UUID>();
  var customIds=new ArrayList<UUID>();
  var seriesIds=new ArrayList<UUID>();
  for(int page=0;page<3;page++) {
   defaultIds.addAll(service.list(filter,PageRequest.of(page,2)).map(EnergyMeasurementResponse::id).getContent());
   customIds.addAll(service.list(filter,PageRequest.of(page,2,customSort)).map(EnergyMeasurementResponse::id).getContent());
   seriesIds.addAll(service.series(filter,PageRequest.of(page,2,customSort)).map(MeasurementSeriesPointResponse::measurementId).getContent());
  }
  assertThat(defaultIds).containsExactly(one,two,three,four,five);
  assertThat(customIds).containsExactly(four,one,two,five,three);
  assertThat(seriesIds).containsExactly(one,two,three,four,five);
  assertThatThrownBy(()->service.list(filter,PageRequest.of(0,2,Sort.by("id"))))
    .isInstanceOf(com.bank.dcp.monitoring.common.exception.InvalidRequestException.class);
  assertThatThrownBy(()->service.series(filter,PageRequest.of(0,2,Sort.by("id"))))
    .isInstanceOf(com.bank.dcp.monitoring.common.exception.InvalidRequestException.class);
 }
 @Test void replayIsStoredIndependentlyOfChangedLinksAndCommitsNoPlaceholder() {
  var body=request("5");var first=service.create(body,"historical","stable");
  assertThat(jdbc.queryForObject("select count(*) from measurement_import_keys where response_json is null",Long.class)).isZero();
  jdbc.execute("TRUNCATE data_centers CASCADE");
  assertThat(service.create(body,"historical","stable")).isEqualTo(first);
  assertThat(count()).isZero();
 }

}
