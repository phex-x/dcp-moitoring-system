package com.bank.dcp.ecology.blockers;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.analytics.AnalysisService;
import com.bank.dcp.ecology.analytics.AnalysisModels.AnalysisRequest;
import com.bank.dcp.ecology.scoring.ScoringService;
import com.bank.dcp.ecology.scoring.ScoringModels.RecalculateRequest;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PublicEcologyMetricsTest extends AbstractEcologyIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired AnalysisService analysis;
    @Autowired ScoringService scoring;
    private static final List<String> FIELDS=List.of("avgAgeDays","maxAgeDays","redundantCopyCount","deduplicationFactor","categoryDuplicateBytes");
    private UUID source() {
        UUID source=UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,status,created_at,updated_at) values (?,'metrics source','OTHER','ACTIVE',now(),now())",source);
        return source;
    }
    private void object(UUID source,int ordinal,Long size,String checksum,String category,String accessed) {
        UUID id=new UUID(source.getMostSignificantBits(),ordinal);
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,size_bytes,checksum_sha256,category,last_accessed_at,discovered_at,updated_at,status) values (?,?,?,'obj','CSV',?,?,?,?::timestamptz,now(),now(),'ACTIVE')",
                id,source,id.toString(),size,checksum,category,accessed);
    }
    private JsonNode getJson(String path)throws Exception {
        return json.readTree(mvc.perform(get(path).header("Authorization","Bearer "+token("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    private RecalculateRequest request(UUID source) {
        return new RecalculateRequest(source,90,null,Instant.parse("2026-01-01T00:00:00Z"),Instant.parse("2026-01-31T00:00:00Z"),1000L,null,null,null);
    }
    @Test void newAggregatesAreAvailableThroughSummaryAndMetricsWithoutRewritingHistory()throws Exception {
        UUID source=source();
        object(source,1,100L,"a".repeat(64),"REPORT","2026-01-01T00:00:00Z");
        object(source,2,100L,"a".repeat(64),"REPORT","2026-02-01T00:00:00Z");
        object(source,3,200L,null,null,null);
        var metrics=scoring.recalculate(request(source));
        var summary=getJson("/api/v1/ecology/analysis/runs/"+metrics.path("analysisRunId").asText());
        var persisted=getJson("/api/v1/ecology/metrics/current?sourceId="+source);
        assertThat(summary.path("redundantCopyCount").asInt()).isEqualTo(1);
        assertThat(summary.path("deduplicationFactor").decimalValue()).isEqualByComparingTo("1.333333");
        assertThat(summary.at("/categoryDuplicateBytes/REPORT").asLong()).isEqualTo(100L);
        assertThat(summary.path("avgAgeDays").isNumber()).isTrue();
        assertThat(summary.path("maxAgeDays").decimalValue()).isGreaterThan(summary.path("avgAgeDays").decimalValue());
        for(String field:FIELDS)assertThat(persisted.get(field)).isEqualTo(summary.get(field));
        String before=jdbc.queryForObject("select document::text from ecology_metric_snapshots where id=?",String.class,UUID.fromString(metrics.path("id").asText()));
        jdbc.update("update data_objects set size_bytes=1 where source_id=?",source);
        assertThat(getJson("/api/v1/ecology/metrics/current?sourceId="+source)).isEqualTo(persisted);
        assertThat(jdbc.queryForObject("select document::text from ecology_metric_snapshots where id=?",String.class,UUID.fromString(metrics.path("id").asText()))).isEqualTo(before);
    }
    @Test void emptyAndUnknownMetadataHaveExplicitNullsAndKnownCopyCounts()throws Exception {
        UUID empty=source();
        var summary=analysis.summary(analysis.run(new AnalysisRequest(empty,90,null)));
        assertThat(summary.path("redundantCopyCount").asInt()).isZero();
        assertThat(summary.path("categoryDuplicateBytes").isEmpty()).isTrue();
        assertThat(summary.path("avgAgeDays").isNull()).isTrue();
        assertThat(summary.path("deduplicationFactor").isNull()).isTrue();
        UUID unknown=source();
        object(unknown,11,100L,"b".repeat(64),null,null);
        object(unknown,12,null,"b".repeat(64),null,null);
        scoring.recalculate(request(unknown));
        var publicMetric=getJson("/api/v1/ecology/metrics/current?sourceId="+unknown);
        assertThat(publicMetric.path("redundantCopyCount").asInt()).isEqualTo(1);
        assertThat(publicMetric.path("deduplicationFactor").isNull()).isTrue();
        assertThat(publicMetric.at("/categoryDuplicateBytes/UNCATEGORIZED").isNull()).isTrue();
        assertThat(publicMetric.path("avgAgeDays").isNull()).isTrue();
    }
    @Test void legacyDocumentsReturnNullForNewFieldsAndStoredJsonRemainsUntouched()throws Exception {
        UUID source=source();
        var metrics=scoring.recalculate(request(source));
        UUID runId=UUID.fromString(metrics.path("analysisRunId").asText());
        UUID metricId=UUID.fromString(metrics.path("id").asText());
        String fields="'{avgAgeDays,maxAgeDays,redundantCopyCount,deduplicationFactor,categoryDuplicateBytes}'::text[]";
        jdbc.update("update analysis_runs set document=document-"+fields+" where id=?",runId);
        jdbc.update("update ecology_metric_snapshots set document=document-"+fields+" where id=?",metricId);
        String stored=jdbc.queryForObject("select document::text from ecology_metric_snapshots where id=?",String.class,metricId);
        var summary=getJson("/api/v1/ecology/analysis/runs/"+runId);
        var metric=getJson("/api/v1/ecology/metrics/current?sourceId="+source);
        var history=getJson("/api/v1/ecology/metrics/history?sourceId="+source).path("items").get(0);
        var report=getJson("/api/v1/ecology/reports/ecology?snapshotId="+metricId).path("metrics");
        for(String field:FIELDS) {
            assertThat(summary.has(field)).isTrue();assertThat(summary.get(field).isNull()).isTrue();
            assertThat(metric.get(field).isNull()).isTrue();assertThat(history.get(field).isNull()).isTrue();assertThat(report.get(field).isNull()).isTrue();
        }
        assertThat(jdbc.queryForObject("select document::text from ecology_metric_snapshots where id=?",String.class,metricId)).isEqualTo(stored);
    }
}
