package com.bank.dcp.ecology.acceptance;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Независимые проверки границ транзакции и JSON после строгой настройки Jackson. */
class CatalogBoundaryAcceptanceTest extends AbstractEcologyIntegrationTest {
    private static final String SOURCES = "/api/v1/ecology/sources";
    private static final String OBJECTS = "/api/v1/ecology/data-objects";
    private final List<UUID> ownedSources = new ArrayList<>();
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanOwnCatalog() {
        for (UUID source : ownedSources) {
            jdbc.update("delete from data_objects where source_id = ?", source);
            jdbc.update("delete from data_sources where id = ?", source);
        }
    }

    @Test
    void invalidMultiFieldPatchRollsBackAllChangesAndLeavesIdentityAvailable() throws Exception {
        String source = createSource();
        JsonNode original = createObject(Map.of("sourceId", source, "externalObjectId", "rollback-report",
                "name", "Original", "dataType", "CSV", "category", "Finance",
                "createdAtSource", "2026-01-01T00:00:00Z", "modifiedAtSource", "2026-01-02T00:00:00Z"));
        String path = OBJECTS + "/" + original.path("id").asText();
        JsonNode stored = json.readTree(mvc.perform(authorized(get(path)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        mvc.perform(authorized(patch(path)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Must rollback\",\"category\":\"Must rollback\",\"modifiedAtSource\":\"2025-01-01T00:00:00Z\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        JsonNode after = json.readTree(mvc.perform(authorized(get(path)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(after).isEqualTo(stored);
        mvc.perform(authorized(patch(path)).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Valid update\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Valid update"));
    }

    @Test
    void isoOffsetAndHeterogeneousMetadataRoundTripWithoutScalarCoercion() throws Exception {
        String source = createSource();
        Map<String, Object> metadata = Map.of("enabled", true, "count", 7,
                "values", List.of("text", 12, false), "nested", Map.of("ratio", 1.5));
        JsonNode created = createObject(Map.of("sourceId", source, "externalObjectId", "offset-report",
                "name", "Offset report", "dataType", "JSON", "createdAtSource", "2026-01-01T03:00:00+03:00",
                "metadata", metadata));
        String path = OBJECTS + "/" + created.path("id").asText();
        JsonNode fetched = json.readTree(mvc.perform(authorized(get(path)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(fetched.path("createdAtSource").asText()).isEqualTo("2026-01-01T00:00:00Z");
        assertThat(fetched.path("metadata")).isEqualTo(json.valueToTree(metadata));
        mvc.perform(authorized(get(OBJECTS)).param("sourceId", source)
                        .param("createdFrom", "2026-01-01T03:00:00+03:00")
                        .param("createdTo", "2026-01-01T03:00:00+03:00"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
    }

    private String createSource() throws Exception {
        JsonNode source = json.readTree(mvc.perform(authorized(post(SOURCES)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("name", "acceptance-" + UUID.randomUUID(), "type", "OTHER"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray());
        String id = source.path("id").asText();
        ownedSources.add(UUID.fromString(id));
        return id;
    }

    private JsonNode createObject(Map<String, Object> body) throws Exception {
        return json.readTree(mvc.perform(authorized(post(OBJECTS)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray());
    }

    private MockHttpServletRequestBuilder authorized(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + token("DATA_STEWARD"));
    }
}
