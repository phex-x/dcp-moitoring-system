package com.bank.dcp.ecology.acceptance.inventoryretention;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Независимые HTTP/DB сценарии с настоящими payload и аудитом, без mock бизнес-сервисов. */
class InventoryRetentionAcceptanceTest extends AbstractEcologyIntegrationTest {
    private static final String BASE = "/api/v1/ecology";
    private final String steward = token("DATA_STEWARD");
    private final String storage = token("STORAGE_ADMIN");
    private final String auditor = token("AUDITOR");
    private final List<UUID> sources = new ArrayList<>();
    @Autowired JdbcTemplate jdbc;

    @AfterEach void cleanOnlyOwnData() throws Exception {
        for (UUID source : sources) {
            jdbc.update("delete from recommendations where snapshot_id in (select id from ecology_metric_snapshots where source_id=?)", source);
            jdbc.update("delete from ecology_indexes where snapshot_id in (select id from ecology_metric_snapshots where source_id=?)", source);
            jdbc.update("delete from ecology_metric_snapshots where source_id=?", source);
            jdbc.update("delete from analysis_runs where source_id=?", source);
            jdbc.update("delete from retention_actions where source_id=?", source);
            jdbc.update("delete from retention_policies where source_id=?", source);
            jdbc.update("delete from inventory_jobs where source_id=?", source);
            jdbc.update("delete from inventory_demo_archives where source_id=?", source);
            jdbc.update("delete from inventory_demo_objects where source_id=?", source);
            jdbc.update("delete from inventory_demo_sources where source_id=?", source);
            jdbc.update("delete from ecology_outbox_events where aggregate_id=?", source);
            jdbc.update("delete from data_objects where source_id=?", source);
            jdbc.update("delete from data_sources where id=?", source);
        }
        for (String token : List.of(steward, storage, auditor))
            jdbc.update("delete from audit_events where actor_user_id=?", subject(token));
    }

    @Test void completeHttpFlowArchivesAndDeletesRealBytesWithoutResurrectingHistory() throws Exception {
        UUID source = source();
        JsonNode scan = call(post(BASE + "/sources/" + source + "/inventory").header("Idempotency-Key", "scan-1"), steward, null, 201);
        assertThat(scan.path("foundCount").asInt()).isEqualTo(4);
        assertThat(scan.path("createdCount").asInt()).isEqualTo(4);
        assertThat(scan.path("actorUserId").asText()).isEqualTo(subject(steward).toString());
        JsonNode replay = call(post(BASE + "/sources/" + source + "/inventory").header("Idempotency-Key", "scan-1"), steward, null, 200);
        assertThat(replay.path("id")).isEqualTo(scan.path("id"));
        assertThat(replay.path("replayed").asBoolean()).isTrue();
        assertThat(count("inventory_jobs", source)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ecology_outbox_events where aggregate_id=?", Long.class, source)).isEqualTo(1);
        assertThat(call(get(BASE + "/inventory/jobs/" + scan.path("id").asText()), auditor, null, 200).path("status").asText()).isEqualTo("SUCCEEDED");

        JsonNode calculation = call(post(BASE + "/recalculate"), steward, Map.of("sourceId", source,
                "periodStart", "2026-01-01T00:00:00Z", "periodEnd", "2026-01-31T00:00:00Z", "volumeBudgetBytes", 1000), 201);
        JsonNode persistedMetrics = call(get(BASE + "/metrics/current").param("sourceId", source.toString()), storage, null, 200);
        assertThat(persistedMetrics.path("avgAgeDays").isNumber()).isTrue();
        assertThat(persistedMetrics.path("redundantCopyCount").asInt()).isEqualTo(1);
        assertThat(persistedMetrics.path("deduplicationFactor").decimalValue()).isGreaterThan(java.math.BigDecimal.ONE);
        String runId = calculation.path("analysisRunId").asText();
        JsonNode originalRun = call(get(BASE + "/analysis/runs/" + runId), auditor, null, 200);
        JsonNode policy = policy(source, 30, 90, 365, true);
        JsonNode evaluation = call(post(BASE + "/retention/evaluate"), steward, Map.of("policyId", policy.path("id").asText()), 200);
        assertThat(evaluation.path("createdCount").asInt()).isEqualTo(3);
        JsonNode unchanged = call(post(BASE + "/retention/evaluate"), steward, Map.of("policyId", policy.path("id").asText()), 200);
        assertThat(unchanged.path("createdCount").asInt()).isZero();
        assertThat(unchanged.path("reusedCount").asInt()).isEqualTo(3);
        JsonNode actions = call(get(BASE + "/retention/actions").param("policyId", policy.path("id").asText()), storage, null, 200);
        assertThat(actions.path("items")).hasSize(3);
        for (JsonNode action : actions.path("items")) {
            String id = action.path("id").asText();
            call(post(BASE + "/retention/actions/" + id + "/execute"), storage, null, 422);
            call(post(BASE + "/retention/actions/" + id + "/approve"), steward, null, 403);
            JsonNode approved = call(post(BASE + "/retention/actions/" + id + "/approve"), storage, null, 200);
            assertThat(approved.path("approvedBy").asText()).isEqualTo(subject(storage).toString());
            JsonNode executed = call(post(BASE + "/retention/actions/" + id + "/execute"), storage, null, 200);
            JsonNode again = call(post(BASE + "/retention/actions/" + id + "/execute"), storage, null, 200);
            assertThat(again).isEqualTo(executed);
            assertThat(jdbc.queryForObject("select count(*) from audit_events where action='RETENTION_EXECUTED' and resource_id=?", Long.class, UUID.fromString(id))).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("select count(*) from inventory_demo_archives where source_id=?", Long.class, source)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from inventory_demo_objects where source_id=? and payload is not null", Long.class, source)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from inventory_demo_objects where source_id=? and storage_state='DELETED' and payload is null", Long.class, source)).isEqualTo(1);
        assertThat(count("data_objects", source)).isEqualTo(4);
        JsonNode rescan = call(post(BASE + "/sources/" + source + "/inventory"), steward, null, 201);
        assertThat(rescan.path("foundCount").asInt()).isEqualTo(3);
        assertThat(rescan.path("createdCount").asInt()).isZero();
        assertThat(jdbc.queryForObject("select storage_state from inventory_demo_objects where source_id=? and external_object_id='demo-old'", String.class, source)).isEqualTo("DELETED");
        assertThat(call(get(BASE + "/analysis/runs/" + runId), auditor, null, 200)).isEqualTo(originalRun);
        assertThat(call(get(BASE + "/metrics/current").param("sourceId", source.toString()), storage, null, 200)).isEqualTo(persistedMetrics);
        JsonNode audit = call(get(BASE + "/audit/events").param("actorUserId", subject(storage).toString()).param("action", "RETENTION_EXECUTED"), auditor, null, 200);
        assertThat(audit.path("totalElements").asInt()).isEqualTo(3);
        for (JsonNode event : audit.path("items")) {
            assertThat(event.path("actorUserId").asText()).isEqualTo(subject(storage).toString());
            assertThat(event.path("beforeState").isObject()).isTrue();
            assertThat(event.path("afterState").isObject()).isTrue();
            assertThat(event.path("traceId").asText()).isEqualTo("qa-acceptance");
            assertThat(event.toString()).doesNotContain("old demo log", "duplicate demo report", "Bearer");
        }
    }

    @Test void changedObjectAndPolicyInvalidateApprovalBeforeBytesCanChange() throws Exception {
        UUID source = source(); inventory(source);
        JsonNode policy = policy(source, 30, null, 365, true);
        evaluate(policy);
        JsonNode action = actionFor(source, policy, "demo-old");
        String path = BASE + "/retention/actions/" + action.path("id").asText();
        call(post(path + "/approve"), storage, null, 200);
        UUID object = UUID.fromString(action.path("objectId").asText());
        byte[] before = payload(source, "demo-old");
        call(patch(BASE + "/data-objects/" + object), steward, Map.of("name", "Изменён после approval"), 200);
        call(post(path + "/execute"), storage, null, 422);
        assertThat(payload(source, "demo-old")).isEqualTo(before);
        JsonNode evaluation = evaluate(policy);
        assertThat(evaluation.path("cancelledCount").asInt()).isEqualTo(1);
        JsonNode fresh = actionFor(source, policy, "demo-old");
        assertThat(fresh.path("id")).isNotEqualTo(action.path("id"));
        String freshPath = BASE + "/retention/actions/" + fresh.path("id").asText();
        call(post(freshPath + "/approve"), storage, null, 200);
        call(patch(BASE + "/retention-policies/" + policy.path("id").asText()), steward, Map.of("name", "Новая версия политики"), 200);
        call(post(freshPath + "/execute"), storage, null, 422);
        assertThat(payload(source, "demo-old")).isEqualTo(before);
    }

    @Test void auditFailureRollsBackActualDeleteAndTheActionState() throws Exception {
        UUID source = source(); inventory(source); JsonNode policy = policy(source, 30, null, 365, true); evaluate(policy);
        JsonNode action = actionFor(source, policy, "demo-old"); UUID id = UUID.fromString(action.path("id").asText());
        String path = BASE + "/retention/actions/" + id;
        call(post(path + "/approve"), storage, null, 200);
        byte[] before = payload(source, "demo-old");
        String suffix = id.toString().replace("-", "");
        String function = "qa_audit_" + suffix, trigger = "qa_audit_trigger_" + suffix;
        jdbc.execute("create function " + function + "() returns trigger language plpgsql as $$ begin if new.action='RETENTION_EXECUTED' and new.resource_id='" + id + "'::uuid then raise exception 'qa-private-audit-failure'; end if; return new; end $$");
        jdbc.execute("create trigger " + trigger + " before insert on audit_events for each row execute function " + function + "()");
        try {
            JsonNode error = call(post(path + "/execute"), storage, null, 500);
            assertThat(error.toString()).doesNotContain("qa-private-audit-failure", "insert into", "SQLException");
            assertThat(payload(source, "demo-old")).isEqualTo(before);
            assertThat(jdbc.queryForObject("select status from retention_actions where id=?", String.class, id)).isEqualTo("APPROVED");
            assertThat(jdbc.queryForObject("select storage_state from inventory_demo_objects where source_id=? and external_object_id='demo-old'", String.class, source)).isEqualTo("ACTIVE");
            assertThat(jdbc.queryForObject("select count(*) from audit_events where action='RETENTION_EXECUTED' and resource_id=?", Long.class, id)).isZero();
        } finally {
            jdbc.execute("drop trigger " + trigger + " on audit_events"); jdbc.execute("drop function " + function + "()");
        }
        call(post(path + "/execute"), storage, null, 200);
    }

    @Test void futureRetentionAndManualObjectsAreNeverDeletedByDemoPolicy() throws Exception {
        UUID source = source(); inventory(source);
        UUID old = objectId(source, "demo-old");
        call(patch(BASE + "/data-objects/" + old), steward, Map.of("retentionUntil", Instant.now().plusSeconds(86400).toString()), 200);
        JsonNode manual = call(post(BASE + "/data-objects"), steward, Map.of("sourceId", source, "externalObjectId", "manual-private", "name", "Ручной объект", "dataType", "TEXT", "sizeBytes", 100, "lastAccessedAt", "2020-01-01T00:00:00Z"), 201);
        JsonNode policy = policy(source, 30, null, 365, false);
        assertThat(evaluate(policy).path("createdCount").asInt()).isZero();
        assertThat(payload(source, "demo-old")).isNotEmpty();
        assertThat(jdbc.queryForObject("select status from data_objects where id=?", String.class, UUID.fromString(manual.path("id").asText()))).isEqualTo("ACTIVE");
        call(post(BASE + "/retention/actions/" + UUID.randomUUID() + "/execute"), storage, null, 404);
    }

    @Test void concurrentExecuteReturnsSameResultAndCreatesOneDestructiveAudit() throws Exception {
        UUID source = source(); inventory(source); JsonNode policy = policy(source, 30, null, 365, true); evaluate(policy);
        JsonNode action = actionFor(source, policy, "demo-old"); UUID id = UUID.fromString(action.path("id").asText());
        String path = BASE + "/retention/actions/" + id;
        call(post(path + "/approve"), storage, null, 200);
        CyclicBarrier start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(10, TimeUnit.SECONDS); return call(post(path + "/execute"), storage, null, 200); });
            var second = pool.submit(() -> { start.await(10, TimeUnit.SECONDS); return call(post(path + "/execute"), storage, null, 200); });
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(second.get(30, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("select count(*) from audit_events where action='RETENTION_EXECUTED' and resource_id=?", Long.class, id)).isEqualTo(1);
        assertThat(payload(source, "demo-old")).isNull();
    }

    @Test void unsupportedSourcesAndForgedImmutableFieldsFailWithoutStartingJobs() throws Exception {
        JsonNode source = call(post(BASE + "/sources"), steward, Map.of("name", "unsupported", "type", "OTHER", "externalRef", "file:///private/data"), 201);
        UUID id = UUID.fromString(source.path("id").asText()); sources.add(id);
        call(post(BASE + "/sources/" + id + "/inventory"), steward, null, 422);
        assertThat(count("inventory_jobs", id)).isZero();
        call(post(BASE + "/retention-policies"), steward, Map.of("sourceId", id, "name", "forged", "retentionDays", 30, "deleteAfterDays", 365, "approvedBy", UUID.randomUUID()), 400);
        call(get(BASE + "/audit/events"), steward, null, 403);
    }

    private UUID source() throws Exception {
        UUID id = UUID.fromString(call(post(BASE + "/sources"), steward,
                Map.of("name", "qa-" + UUID.randomUUID(), "type", "OTHER", "externalRef", "demo://default"), 201).path("id").asText());
        sources.add(id); return id;
    }
    private JsonNode inventory(UUID source) throws Exception { return call(post(BASE + "/sources/" + source + "/inventory"), steward, null, 201); }
    private JsonNode policy(UUID source, int retention, Integer archive, Integer delete, boolean approval) throws Exception {
        var body = json.createObjectNode().put("sourceId", source.toString()).put("name", "QA policy").put("retentionDays", retention).put("approvalRequired", approval);
        if (archive != null) body.put("archiveAfterDays", archive); if (delete != null) body.put("deleteAfterDays", delete);
        return call(post(BASE + "/retention-policies"), steward, body, 201);
    }
    private JsonNode evaluate(JsonNode policy) throws Exception { return call(post(BASE + "/retention/evaluate"), steward, Map.of("policyId", policy.path("id").asText()), 200); }
    private JsonNode actionFor(UUID source, JsonNode policy, String external) throws Exception {
        UUID object = objectId(source, external);
        JsonNode page = call(get(BASE + "/retention/actions").param("policyId", policy.path("id").asText()).param("status", "APPROVED"), storage, null, 200);
        for (JsonNode a : page.path("items")) if (a.path("objectId").asText().equals(object.toString())) return a;
        page = call(get(BASE + "/retention/actions").param("policyId", policy.path("id").asText()).param("status", "PENDING_APPROVAL"), storage, null, 200);
        for (JsonNode a : page.path("items")) if (a.path("objectId").asText().equals(object.toString())) return a;
        throw new AssertionError("Кандидат " + external + " не найден");
    }
    private UUID objectId(UUID source, String external) { return jdbc.queryForObject("select id from data_objects where source_id=? and external_object_id=?", UUID.class, source, external); }
    private byte[] payload(UUID source, String external) { return jdbc.queryForObject("select payload from inventory_demo_objects where source_id=? and external_object_id=?", byte[].class, source, external); }
    private long count(String table, UUID source) { return jdbc.queryForObject("select count(*) from " + table + " where source_id=?", Long.class, source); }
    private UUID subject(String token) throws Exception { return UUID.fromString(SignedJWT.parse(token).getJWTClaimsSet().getSubject()); }
    private JsonNode call(MockHttpServletRequestBuilder request, String token, Object body, int expected) throws Exception {
        request.header("Authorization", "Bearer " + token).header("X-Request-Id", "qa-acceptance").header("X-User-Id", UUID.randomUUID().toString());
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray());
    }
}
