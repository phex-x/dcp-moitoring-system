package com.bank.dcp.ecology.catalog;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CatalogApiIntegrationTest extends AbstractEcologyIntegrationTest {
    private static final String SOURCES = "/api/v1/ecology/sources";
    private static final String OBJECTS = "/api/v1/ecology/data-objects";
    private final List<UUID> ownedSources = new ArrayList<>();
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanOwnCatalog() {
        for (UUID id : ownedSources) {
            jdbc.update("update data_objects set parent_object_id = null where source_id = ?", id);
            jdbc.update("delete from data_objects where source_id = ?", id);
            jdbc.update("delete from data_sources where id = ?", id);
        }
    }

    @Test
    void crudPreservesMetadataIdentityAndUsesExplicitInactiveReads() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID source = source(Map.of("name", "  Archive Store  ", "type", "OBJECT_STORAGE",
                "ownerUserId", owner, "department", "  Finance  ", "externalRef", "s3://catalog-only"));
        mvc.perform(authorized(get(SOURCES + "/" + source))).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Archive Store"))
                .andExpect(jsonPath("$.department").value("Finance"))
                .andExpect(jsonPath("$.ownerUserId").value(owner.toString()))
                .andExpect(jsonPath("$.createdAt").isNotEmpty()).andExpect(jsonPath("$.updatedAt").isNotEmpty());
        var object = object(source, Map.of("name", "  Annual report  ", "externalObjectId", "reports/2026.csv",
                "sizeBytes", 100, "category", "Finance", "isDerived", true,
                "checksumSha256", "A".repeat(64), "createdAtSource", "2026-01-01T00:00:00Z",
                "modifiedAtSource", "2026-01-02T00:00:00Z", "metadata", Map.of("origin", "manual", "nested", Map.of("v", 1))));
        String id = object.path("id").asText();
        assertThat(object.path("name").asText()).isEqualTo("Annual report");
        assertThat(object.path("checksumSha256").asText()).isEqualTo("a".repeat(64));
        assertThat(object.path("isDerived").asBoolean()).isTrue();
        assertThat(object.at("/metadata/nested/v").asInt()).isEqualTo(1);
        assertThat(object.path("recordCount").isNull()).isTrue();
        assertThat(object.path("discoveredAt").asText()).isNotBlank();
        mvc.perform(authorized(patch(OBJECTS + "/" + id)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":null,\"category\":\"   \",\"isDerived\":false,\"metadata\":{}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Annual report"))
                .andExpect(jsonPath("$.category").value(nullValue()))
                .andExpect(jsonPath("$.isDerived").value(false)).andExpect(jsonPath("$.metadata").isEmpty());
        mvc.perform(authorized(patch(OBJECTS + "/" + id)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modifiedAtSource\":\"2025-01-01T00:00:00Z\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(authorized(get(OBJECTS + "/" + id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.modifiedAtSource").value("2026-01-02T00:00:00Z"));
        for (int repeat = 0; repeat < 2; repeat++)
            mvc.perform(authorized(delete(OBJECTS + "/" + id))).andExpect(status().isNoContent()).andExpect(content().string(""));
        assertThat(jdbc.queryForObject("select status from data_objects where id = ?", String.class, UUID.fromString(id)))
                .isEqualTo("INACTIVE");
        mvc.perform(authorized(get(OBJECTS + "/" + id))).andExpect(status().isNotFound());
        mvc.perform(authorized(get(OBJECTS + "/" + id).param("includeInactive", "true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(authorized(get(OBJECTS).param("sourceId", source.toString()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(authorized(get(OBJECTS).param("sourceId", source.toString()).param("status", "INACTIVE")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(authorized(post(OBJECTS)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(objectBody(source, Map.of("externalObjectId", "reports/2026.csv")))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RESOURCE_CONFLICT"));
        mvc.perform(authorized(patch(OBJECTS + "/" + id)).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(authorized(delete(SOURCES + "/" + source))).andExpect(status().isNoContent());
        mvc.perform(authorized(get(SOURCES + "/" + source))).andExpect(status().isNotFound());
        mvc.perform(authorized(get(SOURCES + "/" + source).param("includeInactive", "true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        // Деактивация источника сохраняет статусы и доступность его объектов.
        mvc.perform(authorized(get(OBJECTS + "/" + id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(authorized(delete(SOURCES + "/" + source))).andExpect(status().isNoContent());
        mvc.perform(authorized(patch(SOURCES + "/" + source)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}")).andExpect(status().isOk());
    }

    @Test
    void sourceAndParentStateRulesProtectWritesWithoutDeletingChildren() throws Exception {
        UUID firstSource = source(Map.of());
        UUID secondSource = source(Map.of());
        var parent = object(firstSource, Map.of());
        String parentId = parent.path("id").asText();
        mvc.perform(authorized(post(OBJECTS)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(objectBody(secondSource, Map.of("parentObjectId", parentId)))))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"));
        mvc.perform(authorized(post(OBJECTS)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(objectBody(firstSource, Map.of("parentObjectId", UUID.randomUUID())))))
                .andExpect(status().isNotFound());
        var child = object(firstSource, Map.of("parentObjectId", parentId));
        mvc.perform(authorized(delete(OBJECTS + "/" + parentId))).andExpect(status().isNoContent());
        mvc.perform(authorized(post(OBJECTS)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(objectBody(firstSource, Map.of("parentObjectId", parentId)))))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(authorized(get(OBJECTS + "/" + child.path("id").asText()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.parentObjectId").value(parentId));
        mvc.perform(authorized(patch(SOURCES + "/" + firstSource)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"UNAVAILABLE\"}")).andExpect(status().isOk());
        mvc.perform(authorized(post(OBJECTS)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(objectBody(firstSource, Map.of()))))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(authorized(patch(OBJECTS + "/" + child.path("id").asText())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"changed\"}")).andExpect(status().isUnprocessableEntity());
        mvc.perform(authorized(delete(OBJECTS + "/" + child.path("id").asText()))).andExpect(status().isNoContent());
        mvc.perform(authorized(get(OBJECTS + "/" + UUID.randomUUID()))).andExpect(status().isNotFound());
        mvc.perform(authorized(delete(SOURCES + "/" + UUID.randomUUID()))).andExpect(status().isNotFound());
    }

    @Test
    void filtersAreCombinedLiteralInclusiveAndPagedInStableOrder() throws Exception {
        UUID owner = UUID.randomUUID();
        String department = "department-" + UUID.randomUUID();
        UUID source = source(Map.of("type", "DATABASE", "department", department, "ownerUserId", owner));
        var matching = object(source, Map.of("name", "Sales%_2026", "dataType", "CSV", "category", "Reports",
                "ownerRef", "Team-Finance", "checksumSha256", "A".repeat(64), "sizeBytes", 100,
                "createdAtSource", "2026-01-01T00:00:00Z", "modifiedAtSource", "2026-01-02T00:00:00Z",
                "lastAccessedAt", "2026-02-01T00:00:00Z"));
        var equalOne = object(source, Map.of("name", "Equal", "sizeBytes", 200));
        var equalTwo = object(source, Map.of("name", "Equal"));
        mvc.perform(authorized(get(SOURCES).param("department", department.toUpperCase()).param("ownerUserId", owner.toString())
                        .param("type", "DATABASE"))).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(authorized(get(OBJECTS).param("sourceId", source.toString()).param("name", "%_")
                        .param("category", "report").param("dataType", " csv ").param("owner", "FINANCE")
                        .param("checksum", "A".repeat(64)).param("minSizeBytes", "100").param("maxSizeBytes", "100")
                        .param("createdFrom", "2026-01-01T00:00:00Z").param("createdTo", "2026-01-01T00:00:00Z")
                        .param("modifiedFrom", "2026-01-02T00:00:00Z").param("modifiedTo", "2026-01-02T00:00:00Z")
                        .param("lastAccessedFrom", "2026-02-01T00:00:00Z").param("lastAccessedTo", "2026-02-01T00:00:00Z")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(matching.path("id").asText()));
        var stableIds = List.of(equalOne.path("id").asText(), equalTwo.path("id").asText()).stream().sorted().toList();
        for (int page = 0; page < 2; page++)
            mvc.perform(authorized(get(OBJECTS).param("sourceId", source.toString()).param("sort", "name,asc")
                            .param("size", "1").param("page", Integer.toString(page)))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.items[0].id").value(stableIds.get(page)));
        mvc.perform(authorized(get(OBJECTS).param("sourceId", source.toString()).param("page", "100")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(authorized(patch(OBJECTS + "/" + matching.path("id").asText())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ARCHIVED\"}")).andExpect(status().isOk());
        mvc.perform(authorized(get(OBJECTS).param("sourceId", source.toString()).param("status", "ARCHIVED")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(authorized(get(OBJECTS).param("sourceId", source.toString()).param("includeInactive", "true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(authorized(get(OBJECTS).param("sourceId", UUID.randomUUID().toString())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0)).andExpect(jsonPath("$.totalPages").value(0));
    }

    @Test
    void malformedAndImmutableInputReturnsSafeProblemsInsteadOfCoercionOrInternals() throws Exception {
        UUID source = source(Map.of());
        String objectId = object(source, Map.of()).path("id").asText();
        for (String body : List.of(
                "{\"name\":\"\",\"type\":\"DATABASE\"}",
                "{\"name\":\"x\",\"type\":\"MISSING\"}",
                "{\"name\":\"x\",\"type\":\"API\",\"status\":\"ACTIVE\"}",
                "{\"name\":\"x\",\"type\":\"API\",\"unknown\":\"do-not-echo\"}")) {
            assertSafeBadRequest(authorized(post(SOURCES)).contentType(MediaType.APPLICATION_JSON).content(body));
        }
        for (Map<String, Object> override : List.<Map<String, Object>>of(
                Map.of("sizeBytes", -1), Map.of("recordCount", 1.5), Map.of("sizeBytes", "100"),
                Map.of("isDerived", "true"), Map.of("createdAtSource", 1767225600),
                Map.of("metadata", List.of(1, 2)), Map.of("versionNo", 0),
                Map.of("checksumSha256", "invalid-secret-value"), Map.of("id", UUID.randomUUID()))) {
            assertSafeBadRequest(authorized(post(OBJECTS)).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(objectBody(source, override))));
        }
        for (String body : List.of("{\"sourceId\":\"" + source + "\"}", "{\"externalObjectId\":\"changed\"}",
                "{\"parentObjectId\":null}", "{\"name\":\"   \"}"))
            assertSafeBadRequest(authorized(patch(OBJECTS + "/" + objectId)).contentType(MediaType.APPLICATION_JSON).content(body));
        for (Map<String, String> query : List.of(Map.of("page", "-1"), Map.of("size", "0"), Map.of("size", "101"),
                Map.of("sort", "qualityScore,asc"), Map.of("sort", "name,sideways"), Map.of("sort", "name,asc,id"),
                Map.of("status", "invalid-secret-value"), Map.of("sourceId", "invalid-secret-value"),
                Map.of("createdFrom", "invalid-secret-value"), Map.of("minSizeBytes", "-1"),
                Map.of("minSizeBytes", "20", "maxSizeBytes", "10"),
                Map.of("createdFrom", "2026-02-01T00:00:00Z", "createdTo", "2026-01-01T00:00:00Z"))) {
            var request = authorized(get(OBJECTS));
            query.forEach(request::param);
            assertSafeBadRequest(request);
        }
        for (String body : List.of("{\"sizeBytes\":\"100\"}", "{\"recordCount\":1.5}",
                "{\"isDerived\":\"true\"}", "{\"metadata\":[]}", "{\"createdAtSource\":1767225600}"))
            assertSafeBadRequest(authorized(patch(OBJECTS + "/" + objectId)).contentType(MediaType.APPLICATION_JSON).content(body));
        for (String body : List.of("{\"id\":\"" + source + "\"}", "{\"name\":\"   \"}",
                "{\"type\":\"invalid-secret-value\"}"))
            assertSafeBadRequest(authorized(patch(SOURCES + "/" + source)).contentType(MediaType.APPLICATION_JSON).content(body));
        for (Map<String, String> query : List.of(Map.of("ownerUserId", "invalid-secret-value"),
                Map.of("type", "invalid-secret-value"), Map.of("status", "invalid-secret-value"),
                Map.of("size", "101"), Map.of("sort", "qualityScore,asc"))) {
            var request = authorized(get(SOURCES));
            query.forEach(request::param);
            assertSafeBadRequest(request);
        }
    }

    @Test
    void noOpAndNullPatchesPreserveStoredValuesAndTimestamps() throws Exception {
        UUID source = source(Map.of("department", "Finance"));
        String objectId = object(source, Map.of("sizeBytes", 100, "recordCount", 50,
                "metadata", Map.of("origin", "manual"))).path("id").asText();
        var storedSource = json.readTree(mvc.perform(authorized(get(SOURCES + "/" + source)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        var storedObject = json.readTree(mvc.perform(authorized(get(OBJECTS + "/" + objectId)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        for (String body : List.of("{}", "{\"name\":null,\"department\":null,\"ownerUserId\":null}")) {
            var patched = json.readTree(mvc.perform(authorized(patch(SOURCES + "/" + source))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
            assertThat(patched).isEqualTo(storedSource);
        }
        for (String body : List.of("{}", "{\"sizeBytes\":null,\"recordCount\":null,\"isDerived\":null,\"metadata\":null}")) {
            var patched = json.readTree(mvc.perform(authorized(patch(OBJECTS + "/" + objectId))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
            assertThat(patched).isEqualTo(storedObject);
        }
        mvc.perform(authorized(delete(OBJECTS + "/" + objectId))).andExpect(status().isNoContent());
        var deleted = json.readTree(mvc.perform(authorized(get(OBJECTS + "/" + objectId).param("includeInactive", "true")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        mvc.perform(authorized(delete(OBJECTS + "/" + objectId))).andExpect(status().isNoContent());
        mvc.perform(authorized(get(OBJECTS + "/" + objectId).param("includeInactive", "true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.updatedAt").value(deleted.path("updatedAt").asText()))
                .andExpect(jsonPath("$.discoveredAt").value(storedObject.path("discoveredAt").asText()));
    }

    private void assertSafeBadRequest(MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request.header("X-Request-Id", "catalog-validation-test"))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.traceId").value("catalog-validation-test")).andExpect(jsonPath("$.details").isArray())
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("java.lang", "Exception", "rejectedValue", "invalid-secret-value", "do-not-echo");
    }

    private UUID source(Map<String, Object> override) throws Exception {
        var body = new LinkedHashMap<String, Object>();
        body.put("name", "catalog-test-" + UUID.randomUUID());
        body.put("type", "DATABASE");
        body.putAll(override);
        var response = mvc.perform(authorized(post(SOURCES)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
        UUID id = UUID.fromString(json.readTree(response).path("id").asText());
        ownedSources.add(id);
        return id;
    }

    private JsonNode object(UUID source, Map<String, Object> override) throws Exception {
        var response = mvc.perform(authorized(post(OBJECTS)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(objectBody(source, override))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }

    private Map<String, Object> objectBody(UUID source, Map<String, Object> override) {
        var body = new LinkedHashMap<String, Object>();
        body.put("sourceId", source);
        body.put("externalObjectId", "external-" + UUID.randomUUID());
        body.put("name", "Report");
        body.put("dataType", "CSV");
        body.putAll(override);
        return body;
    }

    private MockHttpServletRequestBuilder authorized(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + token("DATA_STEWARD"));
    }
}
