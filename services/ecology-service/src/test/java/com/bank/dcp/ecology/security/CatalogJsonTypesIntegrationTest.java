package com.bank.dcp.ecology.security;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CatalogJsonTypesIntegrationTest extends AbstractEcologyIntegrationTest {
    private static final String SOURCES = "/api/v1/ecology/sources";
    private static final String OBJECTS = "/api/v1/ecology/data-objects";

    @Test
    void jsonBodyRejectsCoercedTypesOnCreateAndPatch() throws Exception {
        String authorization = "Bearer " + token("ADMIN");
        String sourceId = json.readTree(mvc.perform(post(SOURCES).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"JSON types\",\"type\":\"OTHER\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asText();
        var object = new LinkedHashMap<String, Object>();
        object.put("sourceId", sourceId);
        object.put("externalObjectId", UUID.randomUUID().toString());
        object.put("name", "ISO metadata");
        object.put("dataType", "table");
        object.put("createdAtSource", "2026-01-01T03:00:00+03:00");
        String objectId = json.readTree(mvc.perform(post(OBJECTS).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(object)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.createdAtSource").value("2026-01-01T00:00:00Z"))
                .andReturn().getResponse().getContentAsString()).path("id").asText();
        for (Map<String, Object> invalid : List.<Map<String, Object>>of(
                Map.of("recordCount", 1.5), Map.of("sizeBytes", "100"), Map.of("isDerived", "true"),
                Map.of("createdAtSource", 1767225600), Map.of("modifiedAtSource", 1.5),
                Map.of("lastAccessedAt", "2026-01-01T00:00:00"), Map.of("retentionUntil", ""),
                Map.of("name", 123), Map.of("category", true), Map.of("metadata", List.of(1, 2)))) {
            var create = new LinkedHashMap<>(object);
            create.put("externalObjectId", UUID.randomUUID().toString());
            create.putAll(invalid);
            mvc.perform(post(OBJECTS).header("Authorization", authorization).contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(create)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
            mvc.perform(patch(OBJECTS + "/" + objectId).header("Authorization", authorization)
                            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(invalid)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        for (String invalid : List.of("{\"name\":123,\"type\":\"OTHER\"}", "{\"name\":\"enum\",\"type\":0}")) {
            mvc.perform(post(SOURCES).header("Authorization", authorization).contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
    }
}
