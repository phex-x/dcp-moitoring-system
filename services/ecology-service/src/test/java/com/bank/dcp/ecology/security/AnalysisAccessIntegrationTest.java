package com.bank.dcp.ecology.security;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AnalysisAccessIntegrationTest extends AbstractEcologyIntegrationTest {
    private static final String BASE = "/api/v1/ecology";
    @Test
    void analysisProfilesReportsAndApplyUseTheirOwnRoleMatrix() throws Exception {
        for (String role : List.of("ADMIN", "DATA_STEWARD", "AUDITOR", "STORAGE_ADMIN", "USER")) {
            String jwt = "Bearer " + token(role);
            boolean steward = List.of("ADMIN", "DATA_STEWARD").contains(role);
            boolean analyst = steward || role.equals("AUDITOR");
            mvc.perform(get(BASE + "/analysis/runs").header("Authorization", jwt))
                    .andExpect(status().is(analyst ? 200 : 403));
            for (String path : List.of("quality-profiles", "storage-cost-profiles", "energy-factors")) {
                mvc.perform(get(BASE + "/" + path).header("Authorization", jwt))
                        .andExpect(status().is(steward ? 200 : 403));
            }
            for (String path : List.of("metrics/history", "index/history")) {
                mvc.perform(get(BASE + "/" + path).header("Authorization", jwt)).andExpect(status().isOk());
            }
            mvc.perform(get(BASE + "/reports/ecology").param("snapshotId", UUID.randomUUID().toString()).header("Authorization", jwt))
                    .andExpect(status().is(List.of("ADMIN", "AUDITOR").contains(role) ? 404 : 403));
            mvc.perform(post(BASE + "/recommendations/" + UUID.randomUUID() + "/apply").header("Authorization", jwt))
                    .andExpect(status().is(steward || role.equals("STORAGE_ADMIN") ? 404 : 403));
            for (String path : List.of("analysis/run", "analysis/duplicates/run", "analysis/dark-data/run", "quality/check")) {
                mvc.perform(post(BASE + "/" + path).header("Authorization", jwt).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"staleDays\":0}"))
                        .andExpect(status().is(steward ? 400 : 403));
            }
            mvc.perform(post(BASE + "/recalculate").header("Authorization", jwt).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().is(steward ? 400 : 403));
            mvc.perform(get(BASE + "/analysis/runs/" + UUID.randomUUID() + "/delete").header("Authorization", jwt))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get(BASE + "/metrics/history")).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/analysis/run").header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }
}
