package com.bank.dcp.ecology.retention;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.common.exception.BusinessRuleViolationException;
import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import com.bank.dcp.ecology.retention.RetentionModels.EvaluationRequest;
import com.bank.dcp.ecology.retention.RetentionModels.PolicyPatchRequest;
import com.bank.dcp.ecology.retention.RetentionModels.PolicyRequest;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

class RetentionServiceIntegrationTest extends AbstractEcologyIntegrationTest {
    @Autowired RetentionService retention;
    @Autowired JdbcTemplate jdbc;
    private final UUID actor = UUID.randomUUID();
    private UUID source;
    private static final byte[] CONTENT = "retention demo payload".getBytes(StandardCharsets.UTF_8);

    @BeforeEach void source() {
        source = UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,external_ref,status,created_at,updated_at) values(?,'Retention fixture','OTHER','demo://default','ACTIVE',now(),now())", source);
        jdbc.update("insert into inventory_demo_sources(source_id,seed_version,seeded_at) values(?,1,now())", source);
    }

    @Test void approvalArchiveDeleteAndIdempotentRepeatKeepRealPayloadAndAuditAtomic() throws Exception {
        UUID object = object("managed", 120, null);
        UUID policy = policy(30, 90, 365, true);
        assertThat(retention.evaluate(new EvaluationRequest(policy), actor, null, "retention-eval").path("createdCount").asLong()).isEqualTo(1);
        assertThat(retention.evaluate(new EvaluationRequest(policy), actor, null, "retention-eval-repeat").path("reusedCount").asLong()).isEqualTo(1);
        UUID action = firstAction(policy);
        assertThatThrownBy(() -> retention.execute(action, actor, null, "premature")).isInstanceOf(BusinessRuleViolationException.class);
        var approved = retention.approve(action, actor, "127.0.0.1", "approve");
        assertThat(approved.path("approvedBy").asText()).isEqualTo(actor.toString());
        String approvedAt = approved.path("approvedAt").asText();
        assertThat(retention.approve(action, UUID.randomUUID(), null, "approve-replay").path("approvedAt").asText()).isEqualTo(approvedAt);
        var executed = retention.execute(action, actor, "127.0.0.1", "archive");
        assertThat(executed.path("status").asText()).isEqualTo("EXECUTED");
        assertThat(jdbc.queryForObject("select payload from inventory_demo_archives where source_id=?", byte[].class, source)).isEqualTo(CONTENT);
        assertThat(jdbc.queryForObject("select payload from inventory_demo_objects where source_id=?", byte[].class, source)).isNull();
        assertThat(status(object)).isEqualTo("ARCHIVED");
        long auditCount = auditCount(action, "RETENTION_EXECUTED");
        assertThat(retention.execute(action, actor, null, "archive-replay").path("executedAt")).isEqualTo(executed.path("executedAt"));
        assertThat(auditCount(action, "RETENTION_EXECUTED")).isEqualTo(auditCount);

        retention.patchPolicy(policy, new PolicyPatchRequest(null, null, null, null, 100, null, null), actor, null, "delete-policy");
        retention.evaluate(new EvaluationRequest(policy), actor, null, "delete-eval");
        UUID deletion = retention.actions(source, policy, "PENDING_APPROVAL", 0, 20).items().stream()
                .filter(row -> row.path("action").asText().equals("DELETE")).map(row -> UUID.fromString(row.path("id").asText())).findFirst().orElseThrow();
        retention.approve(deletion, actor, null, "delete-approve");
        retention.execute(deletion, actor, null, "delete");
        assertThat(jdbc.queryForObject("select count(*) from inventory_demo_archives where source_id=?", Long.class, source)).isZero();
        assertThat(jdbc.queryForObject("select storage_state from inventory_demo_objects where source_id=?", String.class, source)).isEqualTo("DELETED");
        assertThat(status(object)).isEqualTo("INACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from data_objects where id=?", Long.class, object)).isEqualTo(1);
        assertThat(retention.evaluate(new EvaluationRequest(policy), actor, null, "after-delete").path("createdCount").asLong()).isZero();
    }

    @Test void auditInsertFailureRollsBackActualBytesAndExecutionState() throws Exception {
        UUID object = object("rollback", 120, null);
        UUID policy = policy(30, 90, null, false);
        retention.evaluate(new EvaluationRequest(policy), actor, null, "rollback-eval");
        UUID action = firstAction(policy);
        jdbc.execute("alter table audit_events add constraint reject_execution_audit check(action <> 'RETENTION_EXECUTED') not valid");
        try {
            assertThatThrownBy(() -> retention.execute(action, actor, null, "rollback")).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("select payload from inventory_demo_objects where source_id=?", byte[].class, source)).isEqualTo(CONTENT);
            assertThat(jdbc.queryForObject("select count(*) from inventory_demo_archives where source_id=?", Long.class, source)).isZero();
            assertThat(jdbc.queryForObject("select status from retention_actions where id=?", String.class, action)).isEqualTo("APPROVED");
            assertThat(status(object)).isEqualTo("ACTIVE");
        } finally { jdbc.execute("alter table audit_events drop constraint reject_execution_audit"); }
        retention.execute(action, actor, null, "retry");
        assertThat(status(object)).isEqualTo("ARCHIVED");
    }

    @Test void changedObjectOrPolicyRequiresReevaluationAndNewApproval() throws Exception {
        UUID object = object("stale", 120, null);
        UUID policy = policy(30, 90, null, true);
        retention.evaluate(new EvaluationRequest(policy), actor, null, "eval");
        UUID action = firstAction(policy);
        jdbc.update("update data_objects set updated_at=updated_at+interval '1 second' where id=?", object);
        assertThatThrownBy(() -> retention.approve(action, actor, null, "stale")).isInstanceOf(BusinessRuleViolationException.class);
        JsonNode refreshed = retention.evaluate(new EvaluationRequest(policy), actor, null, "reevaluate");
        assertThat(refreshed.path("cancelledCount").asLong()).isEqualTo(1);
        assertThat(refreshed.path("createdCount").asLong()).isEqualTo(1);
        UUID replacement = retention.actions(source, policy, "PENDING_APPROVAL", 0, 20).items().stream().map(row -> UUID.fromString(row.path("id").asText())).findFirst().orElseThrow();
        retention.approve(replacement, actor, null, "approve");
        retention.patchPolicy(policy, new PolicyPatchRequest("Changed", null, null, null, null, null, null), actor, null, "patch");
        assertThatThrownBy(() -> retention.execute(replacement, actor, null, "stale-policy")).isInstanceOf(BusinessRuleViolationException.class);
        assertThat(status(object)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select payload from inventory_demo_objects where source_id=?", byte[].class, source)).isEqualTo(CONTENT);
    }

    @Test void retentionUntilProtectsDeletionAndManualObjectsAreNotCandidates() throws Exception {
        UUID protectedObject = object("protected", 500, Instant.now().plus(30, ChronoUnit.DAYS));
        UUID unknownObject = object("unknown", null, null);
        UUID futureObject = object("future", -1, null);
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,size_bytes,last_accessed_at,discovered_at,updated_at,status) values(?,?,'manual','manual','BINARY',20,now()-interval '500 days',now(),now(),'ACTIVE')", UUID.randomUUID(), source);
        UUID policy = policy(30, null, 365, true);
        var result = retention.evaluate(new EvaluationRequest(policy), actor, null, "protected");
        assertThat(result.path("scannedCount").asLong()).isEqualTo(3);
        assertThat(result.path("createdCount").asLong()).isZero();
        assertThat(status(protectedObject)).isEqualTo("ACTIVE");
        assertThat(status(unknownObject)).isEqualTo("ACTIVE");
        assertThat(status(futureObject)).isEqualTo("ACTIVE");
    }

    @Test void policyNoopDoesNotAdvanceVersionAndInvalidThresholdsFail() {
        UUID policy = policy(30, 90, 365, true);
        JsonNode initial = retention.policies(source, 0, 20).items().getFirst();
        long before = auditCount(policy, "POLICY_UPDATED");
        var noop = retention.patchPolicy(policy, new PolicyPatchRequest(null, null, null, null, null, null, null), actor, null, "noop");
        assertThat(noop.path("updatedAt")).isEqualTo(initial.path("updatedAt"));
        assertThat(noop.path("version").asLong()).isEqualTo(1);
        assertThat(auditCount(policy, "POLICY_UPDATED")).isEqualTo(before);
        assertThatThrownBy(() -> policy(30, null, 29, true)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> policy(0, 0, null, true)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> retention.actions(source, policy, "bad", 0, 20)).isInstanceOf(InvalidRequestException.class);
    }

    @Test void concurrentExecuteTransfersBytesAndWritesAuditExactlyOnce() throws Exception {
        UUID object = object("concurrent", 120, null);
        UUID policy = policy(30, 90, null, false);
        retention.evaluate(new EvaluationRequest(policy), actor, null, "eval");
        UUID action = firstAction(policy);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return retention.execute(action, actor, null, "race-1"); });
            var second = pool.submit(() -> { start.await(); return retention.execute(action, actor, null, "race-2"); });
            start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS).path("status").asText()).isEqualTo("EXECUTED");
            assertThat(second.get(15, TimeUnit.SECONDS).path("status").asText()).isEqualTo("EXECUTED");
        }
        assertThat(status(object)).isEqualTo("ARCHIVED");
        assertThat(auditCount(action, "RETENTION_EXECUTED")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from inventory_demo_archives where source_id=?", Long.class, source)).isEqualTo(1);
    }

    private UUID policy(int retentionDays, Integer archiveDays, Integer deleteDays, boolean approval) {
        return UUID.fromString(retention.createPolicy(new PolicyRequest(source, "Demo policy", null, retentionDays, archiveDays, deleteDays, approval, true), actor, null, "policy").path("id").asText());
    }
    private UUID firstAction(UUID policy) { return UUID.fromString(retention.actions(source, policy, null, 0, 20).items().getFirst().path("id").asText()); }
    private long auditCount(UUID resourceId, String action) { return jdbc.queryForObject("select count(*) from audit_events where resource_id=? and action=?", Long.class, resourceId, action); }
    private String status(UUID object) { return jdbc.queryForObject("select status from data_objects where id=?", String.class, object); }
    private UUID object(String externalId, Integer ageDays, Instant retentionUntil) throws Exception {
        UUID id = UUID.randomUUID();
        Instant base = ageDays == null ? null : Instant.now().minus(ageDays, ChronoUnit.DAYS);
        String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(CONTENT));
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,size_bytes,last_accessed_at,modified_at_source,created_at_source,retention_until,checksum_sha256,discovered_at,updated_at,status) values(?,?,?,?,'BINARY',?,?,?,?,?, ?,now(),now(),'ACTIVE')",
                id, source, externalId, externalId, CONTENT.length, stamp(base), stamp(base), stamp(base), stamp(retentionUntil), checksum);
        jdbc.update("insert into inventory_demo_objects(source_id,external_object_id,catalog_object_id,storage_state,payload,document,updated_at) values(?,?,?,'ACTIVE',?,'{}'::jsonb,now())", source, externalId, id, CONTENT);
        return id;
    }
    private static Timestamp stamp(Instant value) { return value == null ? null : Timestamp.from(value); }
}
