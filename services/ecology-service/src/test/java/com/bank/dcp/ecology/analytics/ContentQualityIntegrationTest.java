package com.bank.dcp.ecology.analytics;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.analytics.AnalysisModels.AnalysisRequest;
import com.bank.dcp.ecology.inventory.InventoryService;
import com.bank.dcp.ecology.scoring.ScoringModels.RecalculateRequest;
import com.bank.dcp.ecology.scoring.ScoringService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

class ContentQualityIntegrationTest extends AbstractEcologyIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired InventoryService inventory;
    @Autowired AnalysisService analysis;
    @Autowired ScoringService scoring;

    @Test void managedTextContentCountsAreRecalculatedAndSnapshotsRemainImmutable() {
        UUID source = UUID.randomUUID(), actor=UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,status,external_ref,created_at,updated_at) values(?,'content','OTHER','ACTIVE','demo://default',now(),now())",source);
        inventory.run(source,null,actor,null,"content-test");
        jdbc.update("update inventory_demo_objects set payload=? where source_id=? and external_object_id='demo-current'",
                "ok\n\n\u0001\n".getBytes(StandardCharsets.UTF_8),source);
        inventory.run(source,null,actor,null,"content-test");
        var first=analysis.run(new AnalysisRequest(source,null,null));
        assertThat(first.document().path("totalRecords").asLong()).isEqualTo(6);
        assertThat(first.document().path("invalidRecordCount").asLong()).isEqualTo(2);
        assertThat(first.document().path("emptyRecordCount").asLong()).isEqualTo(1);
        assertThat(first.document().path("anomalousRecordCount").asLong()).isEqualTo(1);
        UUID manual = UUID.randomUUID();
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,discovered_at,updated_at,status) values(?,?,'manual','manual','TEXT',now(),now(),'ACTIVE')",manual,source);
        Instant end=Instant.now();
        var metric=scoring.recalculate(new RecalculateRequest(source,null,null,end.minus(Duration.ofHours(1)),end,1000000L,null,null,null));
        assertThat(metric.path("methodVersion").asText()).isEqualTo("content-v1");
        assertThat(scoring.current(source,"metrics").path("invalidRecordCount").asLong()).isEqualTo(2);
        var results=analysis.results(UUID.fromString(metric.path("analysisRunId").asText()),"qualityResults",0,20,null).items();
        assertThat(results.stream().filter(n->n.path("objectId").asText().equals(manual.toString())).findFirst().orElseThrow().path("totalRecords").isNull()).isTrue();
        jdbc.update("update inventory_demo_objects set payload=? where source_id=? and external_object_id='demo-current'",
                "fixed\n".getBytes(StandardCharsets.UTF_8),source);
        inventory.run(source,null,actor,null,"content-test");
        assertThat(analysis.run(new AnalysisRequest(source,null,null)).document().path("invalidRecordCount").asLong()).isZero();
        assertThat(analysis.get(first.id()).document().path("invalidRecordCount").asLong()).isEqualTo(2);
        jdbc.update("update data_sources set status='INACTIVE' where id=?",source);
    }
}
