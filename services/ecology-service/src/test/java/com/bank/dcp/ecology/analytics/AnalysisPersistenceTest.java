package com.bank.dcp.ecology.analytics;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.analytics.AnalysisModels.AnalysisRequest;
import com.bank.dcp.ecology.analytics.AnalysisModels.QualityProfileRequest;
import com.bank.dcp.ecology.common.exception.BusinessRuleViolationException;
import com.bank.dcp.ecology.common.exception.ResourceNotFoundException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

class AnalysisPersistenceTest extends AbstractEcologyIntegrationTest {
    @Autowired AnalysisService service;
    @Autowired JdbcTemplate jdbc;

    @Test void distinguishesInactiveProfileFromMissingProfileWithoutPersistingRun() {
        var profile = service.createProfile(new QualityProfileRequest("Required owner", List.of("ownerRef"), null, null, null));
        UUID id = UUID.fromString(profile.path("id").asText());
        jdbc.update("update quality_profiles set active=false where id=?", id);
        long before = jdbc.queryForObject("select count(*) from analysis_runs", Long.class);
        assertThatThrownBy(() -> service.run(new AnalysisRequest(null, 90, id)))
                .isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> service.run(new AnalysisRequest(null, 90, UUID.randomUUID())))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(jdbc.queryForObject("select count(*) from analysis_runs", Long.class)).isEqualTo(before);
    }

    @Test void tiedRunHistoryUsesAscendingIdsAndExactSourceScope() {
        UUID source = UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,status,created_at,updated_at) values (?,'history source','OTHER','ACTIVE',now(),now())", source);
        UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID high = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        for (UUID id : List.of(high, low)) {
            jdbc.update("insert into analysis_runs(id,source_id,created_at,document) values (?,?,'2026-01-01Z','{}')", id, source);
        }
        assertThat(service.history(source, 0, 20).items()).extracting(node -> node.path("id").asText())
                .containsExactly(low.toString(), high.toString());
        assertThat(service.history(null, 0, 100).items()).noneMatch(node -> node.path("sourceId").asText().equals(source.toString()));
    }
}
