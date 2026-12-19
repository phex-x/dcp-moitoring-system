package com.bank.dcp.ecology.scoring;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.common.exception.*;
import com.bank.dcp.ecology.scoring.ScoringModels.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.*;

class ScoringPersistenceTest extends AbstractEcologyIntegrationTest {
    @Autowired ScoringService service;
    @Autowired JdbcTemplate jdbc;
    @BeforeEach void schema() {
        for(String name:new String[]{"analysis_runs","ecology_metric_snapshots"}) {
            if(Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is null",Boolean.class,name)))
                new ResourceDatabasePopulator(new ClassPathResource("db/changelog/sql/migration/"+(name.equals("analysis_runs")?"002-analysis.sql":"003-scoring.sql"))).execute(jdbc.getDataSource());
        }
    }
    private RecalculateRequest request(UUID scope,UUID cost,UUID energy) {
        return new RecalculateRequest(scope,90,null,Instant.parse("2026-01-01T00:00:00Z"),Instant.parse("2026-01-31T00:00:00Z"),4000000000L,null,cost,energy);
    }
    @Test void immutableSnapshotUnionSavingsAndIdempotentApply() {
        UUID source=UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,status,created_at,updated_at) values (?,'score source','OTHER','ACTIVE',now(),now())",source);
        for(int i=0;i<2;i++)jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,size_bytes,last_accessed_at,retention_until,checksum_sha256,discovered_at,updated_at,status) values (?,?,?,'obj','CSV',1000000000,'2020-01-01Z','2021-01-01Z',?,now(),now(),'ACTIVE')",UUID.randomUUID(),source,"object"+i,"a".repeat(64));
        var cost=service.createCostProfile(new CostProfileRequest("cost","disk",new BigDecimal("2"),"USD","manual",LocalDate.of(2020,1,1),null));
        var energy=service.createEnergyFactor(new EnergyFactorRequest("energy",new BigDecimal("3"),"manual",LocalDate.of(2020,1,1),null));
        var result=service.recalculate(request(source,UUID.fromString(cost.path("id").asText()),UUID.fromString(energy.path("id").asText())));
        assertThat(result.path("potentialSavingsCost").decimalValue()).isEqualByComparingTo("4");
        assertThat(result.path("potentialSavingsEnergyKwh").decimalValue()).isEqualByComparingTo("6");
        assertThat(result.path("ecologyIndex").isNull()).isTrue();
        UUID snapshot=UUID.fromString(result.path("id").asText());
        var recs=service.recommendations(snapshot,0,20); assertThat(recs.totalElements()).isEqualTo(2);
        UUID rec=UUID.fromString(recs.items().getFirst().path("id").asText());
        var applied=service.apply(rec); assertThat(service.apply(rec)).isEqualTo(applied);
        assertThat(service.report(snapshot).at("/recommendationsSummary/applied").asLong()).isEqualTo(1);
        jdbc.update("update data_objects set size_bytes=1 where source_id=?",source);
        assertThat(service.current(source,"metrics")).isEqualTo(result);
        assertThat(service.history(null,"metrics",0,20).items()).noneMatch(node->node.path("id").asText().equals(snapshot.toString()));
        assertThat(jdbc.queryForObject("select count(*) from data_objects where source_id=? and status='ACTIVE'",Long.class,source)).isEqualTo(2);
    }
    @Test void failedScoringLeavesNoAnalysisRun() {
        long before=jdbc.queryForObject("select count(*) from analysis_runs",Long.class);
        assertThatThrownBy(()->service.recalculate(request(null,UUID.randomUUID(),null))).isInstanceOf(ResourceNotFoundException.class);
        assertThat(jdbc.queryForObject("select count(*) from analysis_runs",Long.class)).isEqualTo(before);
        assertThatThrownBy(()->service.recalculate(new RecalculateRequest(null,90,null,Instant.now(),Instant.now().plusSeconds(10),0L,null,null,null))).isInstanceOf(InvalidRequestException.class);
    }
}
