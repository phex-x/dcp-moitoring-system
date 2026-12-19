package com.bank.dcp.ecology.acceptance;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.analytics.AnalysisService;
import com.bank.dcp.ecology.scoring.ScoringService;
import com.bank.dcp.ecology.scoring.ScoringModels.RecalculateRequest;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Независимые проверки HTTP-контракта и атомарности пересчёта на PostgreSQL. */
class AnalysisAcceptanceTest extends AbstractEcologyIntegrationTest {
    private static final String BASE = "/api/v1/ecology";
    private final List<UUID> sources = new ArrayList<>();
    @Autowired JdbcTemplate jdbc;
    @Autowired AnalysisService analysis;
    @Autowired ScoringService scoring;

    @AfterEach void cleanup() {
        for (UUID source : sources) {
            jdbc.update("delete from recommendations where snapshot_id in (select id from ecology_metric_snapshots where source_id=?)",source);
            jdbc.update("delete from ecology_indexes where snapshot_id in (select id from ecology_metric_snapshots where source_id=?)",source);
            jdbc.update("delete from ecology_metric_snapshots where source_id=?",source);
            jdbc.update("delete from analysis_runs where source_id=?",source);
            jdbc.update("delete from data_objects where source_id=?",source);
            jdbc.update("delete from data_sources where id=?",source);
        }
    }

    @Test void overlapsUnknownSizesAndInactiveObjectsPreserveSnapshotMeaning() throws Exception {
        UUID source=source();
        UUID first=UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID second=UUID.fromString("00000000-0000-0000-0000-000000000002");
        object(first,source,100L,"a".repeat(64),null);
        object(second,source,null,"a".repeat(64),Instant.parse("2020-01-01T00:00:00Z"));
        jdbc.update("update data_objects set retention_until='2021-01-01Z' where id=?",second);
        UUID inactive=UUID.randomUUID(); object(inactive,source,999L,null,null);
        jdbc.update("update data_objects set status='INACTIVE' where id=?",inactive);
        JsonNode metric=recalculate(source);
        assertThat(metric.path("totalBytes").isNull()).isTrue();
        assertThat(metric.path("reclaimableBytes").isNull()).isTrue();
        assertThat(metric.path("estimatedStorageCost").isNull()).isTrue();
        assertThat(metric.path("totalRecords").isNull()).isTrue();
        UUID snapshot=UUID.fromString(metric.path("id").asText());
        var recommendations=scoring.recommendations(snapshot,0,20);
        assertThat(recommendations.totalElements()).isEqualTo(1);
        JsonNode rec=recommendations.items().getFirst();
        assertThat(rec.path("objectId").asText()).isEqualTo(second.toString());
        assertThat(rec.path("type").asText()).isEqualTo("DUPLICATE_REVIEW");
        assertThat(rec.path("estimatedFreeBytes").isNull()).isTrue();
        UUID run=UUID.fromString(metric.path("analysisRunId").asText());
        assertThat(analysis.get(run).document().path("objectCount").asInt()).isEqualTo(2);
        assertThat(analysis.results(run,"duplicates",0,20,null).items().getFirst().path("canonicalObjectId").asText()).isEqualTo(first.toString());
        JsonNode persisted=scoring.current(source,"metrics");
        jdbc.update("update data_objects set size_bytes=1,checksum_sha256=null where source_id=?",source);
        assertThat(scoring.current(source,"metrics")).isEqualTo(persisted);
        JsonNode applied=scoring.apply(UUID.fromString(rec.path("id").asText()));
        assertThat(scoring.apply(UUID.fromString(rec.path("id").asText()))).isEqualTo(applied);
        assertThat(jdbc.queryForObject("select count(*) from data_objects where source_id=?",Long.class,source)).isEqualTo(3);
        assertThat(scoring.report(snapshot).at("/recommendationsSummary/applied").asInt()).isEqualTo(1);
    }

    @Test void explicitProfilesProduceHandCalculatedIndexAndStorageEstimates() throws Exception {
        UUID source=source(); UUID a=UUID.fromString("00000000-0000-0000-0000-000000000003"),b=UUID.fromString("00000000-0000-0000-0000-000000000004");
        object(a,source,1000000000L,"b".repeat(64),Instant.now());
        object(b,source,1000000000L,"b".repeat(64),Instant.parse("2020-01-01T00:00:00Z"));
        jdbc.update("update data_objects set owner_ref='owner' where id=?",a);
        JsonNode profile=postJson("/quality-profiles",Map.of("name","QA golden","requiredFields",List.of("ownerRef")));
        JsonNode cost=postJson("/storage-cost-profiles",Map.of("name","cost","storageType","DISK","costPerGbMonth",2,"currency","USD","sourceReference","manual","validFrom","2026-01-01","validTo","2026-01-30"));
        JsonNode energy=postJson("/energy-factors",Map.of("name","energy","energyKwhPerGbMonth",3,"sourceReference","manual","validFrom","2026-01-01","validTo","2026-01-30"));
        try {
            Map<String,Object> request=Map.of("sourceId",source,"qualityProfileId",profile.path("id").asText(),"costProfileId",cost.path("id").asText(),"energyFactorId",energy.path("id").asText(),"volumeBudgetBytes",4000000000L,"periodStart","2026-01-01T00:00:00Z","periodEnd","2026-01-31T00:00:00Z");
            JsonNode metric=postJson("/recalculate",request);
            for(String field:List.of("totalBytes","duplicateBytes","staleBytes","reclaimableBytes"))
                assertThat(metric.path(field).longValue()).as(field).isEqualTo(field.equals("totalBytes")?2000000000L:1000000000L);
            assertThat(metric.path("qualityScore").decimalValue()).isEqualByComparingTo("50");
            assertThat(metric.path("ecologyIndex").decimalValue()).isEqualByComparingTo("50");
            assertThat(metric.path("estimatedStorageCost").decimalValue()).isEqualByComparingTo("4");
            assertThat(metric.path("estimatedStorageEnergyKwh").decimalValue()).isEqualByComparingTo("6");
            assertThat(metric.path("potentialSavingsCost").decimalValue()).isEqualByComparingTo("2");
            assertThat(metric.path("potentialSavingsEnergyKwh").decimalValue()).isEqualByComparingTo("3");
            var results=analysis.results(UUID.fromString(metric.path("analysisRunId").asText()),"qualityResults",0,20,"qualityScore,desc");
            assertThat(results.items().getFirst().path("objectId").asText()).isEqualTo(a.toString());
            assertThat(results.items().getLast().path("objectId").asText()).isEqualTo(b.toString());
            assertThat(scoring.history(null,"metrics",0,100).items()).noneMatch(n->n.path("id").asText().equals(metric.path("id").asText()));
        } finally {
            // Сначала убрать immutable snapshots, затем принадлежащие только тесту профили.
            cleanup(); sources.clear();
            jdbc.update("delete from quality_profiles where id=?",UUID.fromString(profile.path("id").asText()));
            jdbc.update("delete from storage_cost_profiles where id=?",UUID.fromString(cost.path("id").asText()));
            jdbc.update("delete from energy_factors where id=?",UUID.fromString(energy.path("id").asText()));
        }
    }

    @Test void failureAfterAnalysisInsertRollsBackRunAndMetricTogether() {
        UUID source=source(); object(UUID.randomUUID(),source,10L,null,null);
        jdbc.execute("alter table ecology_indexes add constraint qa_reject_index check (false) not valid");
        try { assertThatThrownBy(()->recalculate(source)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class); }
        finally { jdbc.execute("alter table ecology_indexes drop constraint qa_reject_index"); }
        assertThat(jdbc.queryForObject("select count(*) from analysis_runs where source_id=?",Long.class,source)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ecology_metric_snapshots where source_id=?",Long.class,source)).isZero();
    }

    @Test void inactiveProfileIsBusinessViolationAndMissingProfileIsNotFound() throws Exception {
        UUID source=source();
        JsonNode profile=json.readTree(mvc.perform(post(BASE+"/quality-profiles").header("Authorization","Bearer "+token("DATA_STEWARD"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"QA\",\"requiredFields\":[\"ownerRef\"]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray());
        UUID profileId=UUID.fromString(profile.path("id").asText());
        jdbc.update("update quality_profiles set active=false where id=?",profileId);
        try {
            mvc.perform(post(BASE+"/analysis/run").header("Authorization","Bearer "+token("DATA_STEWARD"))
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("sourceId",source,"qualityProfileId",profileId))))
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"));
            mvc.perform(post(BASE+"/analysis/run").header("Authorization","Bearer "+token("DATA_STEWARD"))
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("sourceId",source,"qualityProfileId",UUID.randomUUID()))))
                    .andExpect(status().isNotFound());
        } finally { jdbc.update("delete from quality_profiles where id=?",profileId); }
    }

    @Test void activeScopeLimitAndOverflowReturn422WithoutPartialRuns() throws Exception {
        UUID source=source();
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,size_bytes,discovered_at,updated_at,status) select gen_random_uuid(),?,n::text,'QA','CSV',1,now(),now(),'ACTIVE' from generate_series(1,5001) n",source);
        runExpect(source,422);
        assertThat(jdbc.queryForObject("select count(*) from analysis_runs where source_id=?",Long.class,source)).isZero();
        jdbc.update("delete from data_objects where source_id=?",source);
        object(UUID.randomUUID(),source,Long.MAX_VALUE,null,null); object(UUID.randomUUID(),source,1L,null,null);
        runExpect(source,422);
        assertThat(jdbc.queryForObject("select count(*) from analysis_runs where source_id=?",Long.class,source)).isZero();
    }

    @Test void lineageCycleAndInactiveSourceDoNotProduceSuccessfulRuns() throws Exception {
        UUID source=source(); UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        object(a,source,1L,null,null); object(b,source,1L,null,null);
        jdbc.update("update data_objects set parent_object_id=? where id=?",a,b);
        jdbc.update("update data_objects set parent_object_id=? where id=?",b,a);
        runExpect(source,422);
        jdbc.update("update data_objects set parent_object_id=null where source_id=?",source);
        jdbc.update("update data_sources set status='INACTIVE' where id=?",source);
        runExpect(source,422);
        runExpect(UUID.randomUUID(),404);
    }

    @Test void jsonTypesAndServerOwnedFieldsAreRejectedBeforeExecution() throws Exception {
        for(String body:List.of("{\"staleDays\":1.5}","{\"staleDays\":\"90\"}","{\"createdAt\":\"2026-01-01T00:00:00Z\"}","{\"staleDays\":0}")) {
            mvc.perform(post(BASE+"/analysis/run").header("Authorization","Bearer "+token("ADMIN"))
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(get(BASE+"/quality/results").param("runId",UUID.randomUUID().toString()).param("size","101")
                .header("Authorization","Bearer "+token("ADMIN"))).andExpect(status().isBadRequest());
    }

    @Test void everyNewEndpointEnforcesExactRoleAndAnonymousAccess() throws Exception {
        record Route(String method,String path,String allowed,String denied) {}
        String id=UUID.randomUUID().toString();
        List<Route> routes=new ArrayList<>();
        for(String path:List.of("/analysis/run","/analysis/duplicates/run","/analysis/dark-data/run","/quality/check","/quality-profiles","/recalculate","/storage-cost-profiles","/energy-factors"))
            routes.add(new Route("POST",path,"DATA_STEWARD","AUDITOR"));
        for(String path:List.of("/analysis/runs","/analysis/runs/"+id,"/duplicates","/versions","/dark-data","/quality/results"))
            routes.add(new Route("GET",path,"AUDITOR","USER"));
        for(String path:List.of("/quality-profiles","/storage-cost-profiles","/energy-factors"))
            routes.add(new Route("GET",path,"DATA_STEWARD","AUDITOR"));
        for(String path:List.of("/metrics/current","/metrics/history","/index/current","/index/history","/recommendations"))
            routes.add(new Route("GET",path,"USER","UNKNOWN"));
        routes.add(new Route("POST","/recommendations/"+id+"/apply","STORAGE_ADMIN","USER"));
        routes.add(new Route("GET","/reports/ecology","AUDITOR","DATA_STEWARD"));
        assertThat(routes).hasSize(24);
        for(Route route:routes) {
            var method=org.springframework.http.HttpMethod.valueOf(route.method());
            mvc.perform(request(method,BASE+route.path())).andExpect(status().isUnauthorized());
            mvc.perform(request(method,BASE+route.path()).header("Authorization","Bearer "+token(route.denied())))
                    .andExpect(status().isForbidden());
            int status=mvc.perform(request(method,BASE+route.path()).header("Authorization","Bearer "+token(route.allowed())))
                    .andReturn().getResponse().getStatus();
            assertThat(status).as(route.method()+" "+route.path()).isIn(200,400,404);
        }
        mvc.perform(get(BASE+"/analysis/runs/"+id+"/extra").header("Authorization","Bearer "+token("ADMIN"))).andExpect(status().isForbidden());
    }

    private JsonNode postJson(String path,Object body) throws Exception {
        return json.readTree(mvc.perform(post(BASE+path).header("Authorization","Bearer "+token("DATA_STEWARD"))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray());
    }
    private void runExpect(UUID source,int status) throws Exception {
        mvc.perform(post(BASE+"/analysis/run").header("Authorization","Bearer "+token("DATA_STEWARD"))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("sourceId",source))))
                .andExpect(status().is(status));
    }
    private JsonNode recalculate(UUID source) {
        return scoring.recalculate(new RecalculateRequest(source,90,null,Instant.parse("2026-01-01T00:00:00Z"),Instant.parse("2026-01-31T00:00:00Z"),1000L,null,null,null));
    }
    private UUID source() {
        UUID id=UUID.randomUUID(); sources.add(id);
        jdbc.update("insert into data_sources(id,name,type,status,created_at,updated_at) values (?,'QA','OTHER','ACTIVE',now(),now())",id); return id;
    }
    private void object(UUID id,UUID source,Long size,String checksum,Instant access) {
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,size_bytes,checksum_sha256,last_accessed_at,discovered_at,updated_at,status) values (?,?,?,'QA','CSV',?,?,?,now(),now(),'ACTIVE')",id,source,id.toString(),size,checksum,access==null?null:java.sql.Timestamp.from(access));
    }
}
