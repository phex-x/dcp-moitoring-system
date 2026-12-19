package com.bank.dcp.ecology.inventory;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.common.exception.BusinessRuleViolationException;
import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import com.bank.dcp.ecology.common.exception.ResourceConflictException;
import com.bank.dcp.ecology.common.exception.ResourceNotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

class InventoryServiceIntegrationTest extends AbstractEcologyIntegrationTest {
    @Autowired InventoryService inventory;
    @Autowired JdbcTemplate jdbc;
    private final UUID actor = UUID.randomUUID();

    @Test void scansRealPayloadAndKeepsIdentityAndTimestampsOnReplayAndNoopScan() throws Exception {
        UUID source = source("ACTIVE", "demo://default");
        JsonNode first = inventory.run(source, "first-key", actor, "127.0.0.1", "inventory-test");
        assertThat(first.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(first.path("foundCount").asInt()).isEqualTo(4);
        assertThat(first.path("createdCount").asInt()).isEqualTo(4);
        assertThat(first.path("replayed").asBoolean()).isFalse();
        var before = jdbc.queryForList("select id,external_object_id,size_bytes,checksum_sha256,discovered_at,updated_at "
                + "from data_objects where source_id=? order by external_object_id", source);
        assertThat(before).hasSize(4);
        byte[] content = "duplicate demo report\n".getBytes(StandardCharsets.UTF_8);
        String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        assertThat(jdbc.queryForObject("select count(*) from data_objects where source_id=? and checksum_sha256=? and size_bytes=?",
                Long.class, source, checksum, content.length)).isEqualTo(2);

        JsonNode replay = inventory.run(source, "first-key", UUID.randomUUID(), null, "replayed-trace");
        assertThat(replay.path("id")).isEqualTo(first.path("id"));
        assertThat(replay.path("actorUserId")).isEqualTo(first.path("actorUserId"));
        assertThat(replay.path("replayed").asBoolean()).isTrue();
        assertThat(count("inventory_jobs", source)).isEqualTo(1);
        assertThat(events(source)).isEqualTo(1);
        assertThat(audits(source, "INVENTORY_SUCCEEDED")).isEqualTo(1);

        JsonNode second = inventory.run(source, null, actor, "127.0.0.1", "inventory-second");
        assertThat(second.path("createdCount").asInt()).isZero();
        assertThat(second.path("updatedCount").asInt()).isZero();
        assertThat(jdbc.queryForList("select id,external_object_id,size_bytes,checksum_sha256,discovered_at,updated_at "
                + "from data_objects where source_id=? order by external_object_id", source)).isEqualTo(before);
        assertThat(count("inventory_jobs", source)).isEqualTo(2);
        assertThat(events(source)).isEqualTo(2);
        assertThat(inventory.jobs(source, "SUCCEEDED", 0, 1).totalElements()).isEqualTo(2);
        assertThat(inventory.jobs(source, "SUCCEEDED", 0, 1).items()).hasSize(1);
    }

    @Test void archivedAndDeletedStorageNeverResurrectAndUnmanagedRowsAreUntouched() {
        UUID source = source("ACTIVE", "demo://default");
        inventory.run(source, null, actor, null, "seed");
        UUID deleted = jdbc.queryForObject("select id from data_objects where source_id=? and external_object_id='demo-old'",
                UUID.class, source);
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,discovered_at,updated_at,status) "
                        + "values (?,?,'manual-extra','Manual','TEXT',now(),now(),'ACTIVE')", UUID.randomUUID(), source);
        jdbc.update("insert into inventory_demo_archives(source_id,external_object_id,payload,archived_at) "
                + "select source_id,external_object_id,payload,now() from inventory_demo_objects "
                + "where source_id=? and external_object_id='demo-copy-1'", source);
        jdbc.update("update inventory_demo_objects set storage_state='ARCHIVED',payload=null "
                + "where source_id=? and external_object_id='demo-copy-1'", source);
        jdbc.update("update inventory_demo_objects set storage_state='DELETED',payload=null "
                + "where source_id=? and external_object_id='demo-old'", source);

        JsonNode scanned = inventory.run(source, null, actor, null, "after-retention");
        assertThat(scanned.path("foundCount").asInt()).isEqualTo(3);
        assertThat(scanned.path("deletedCount").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select status from data_objects where id=?", String.class, deleted)).isEqualTo("INACTIVE");
        assertThat(jdbc.queryForObject("select status from data_objects where source_id=? and external_object_id='demo-copy-1'",
                String.class, source)).isEqualTo("ARCHIVED");
        assertThat(jdbc.queryForObject("select status from data_objects where source_id=? and external_object_id='manual-extra'",
                String.class, source)).isEqualTo("ACTIVE");
        assertThat(count("data_objects", source)).isEqualTo(5);
        assertThat(inventory.run(source, null, actor, null, "again").path("deletedCount").asInt()).isZero();
        assertThat(jdbc.queryForObject("select payload is null from inventory_demo_objects "
                + "where source_id=? and external_object_id='demo-old'", Boolean.class, source)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from inventory_demo_sources where source_id=?", Long.class, source)).isEqualTo(1);
    }

    @Test void changedPayloadUpdatesOneExistingObjectInsteadOfCreatingAnotherIdentity() throws Exception {
        UUID source = source("ACTIVE", "demo://default");
        inventory.run(source, null, actor, null, "initial-payload");
        var old = jdbc.queryForMap("select id,discovered_at from data_objects where source_id=? and external_object_id='demo-current'", source);
        var untouched = jdbc.queryForList("select id,updated_at from data_objects where source_id=? and external_object_id<>'demo-current' order by id", source);
        byte[] replacement = "replacement demo report with additional records\n".getBytes(StandardCharsets.UTF_8);
        jdbc.update("update inventory_demo_objects set payload=?,document=jsonb_set(document,'{name}','\"Обновлённый отчёт\"'::jsonb) "
                + "where source_id=? and external_object_id='demo-current'", replacement, source);
        JsonNode scanned = inventory.run(source, null, actor, null, "updated-payload");
        assertThat(scanned.path("createdCount").asInt()).isZero();
        assertThat(scanned.path("updatedCount").asInt()).isEqualTo(1);
        var current = jdbc.queryForMap("select id,discovered_at,size_bytes,name,checksum_sha256 from data_objects "
                + "where source_id=? and external_object_id='demo-current'", source);
        assertThat(current.get("id")).isEqualTo(old.get("id"));
        assertThat(current.get("discovered_at")).isEqualTo(old.get("discovered_at"));
        assertThat(current.get("size_bytes")).isEqualTo((long) replacement.length);
        assertThat(current.get("name")).isEqualTo("Обновлённый отчёт");
        assertThat(current.get("checksum_sha256")).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(replacement)));
        assertThat(jdbc.queryForList("select id,updated_at from data_objects where source_id=? and external_object_id<>'demo-current' order by id", source)).isEqualTo(untouched);
        assertThat(count("data_objects", source)).isEqualTo(4);
    }

    @Test void manualIdentityCollisionRollsBackSeedAndCatalogButPersistsSafeFailedJob() {
        UUID source = source("ACTIVE", "demo://default");
        jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,discovered_at,updated_at,status) "
                        + "values (?,?,'demo-copy-1','Manual collision','TEXT',now(),now(),'ACTIVE')", UUID.randomUUID(), source);
        assertThatThrownBy(() -> inventory.run(source, "collision", actor, null, "collision-test"))
                .isInstanceOf(ResourceConflictException.class);
        assertThat(count("data_objects", source)).isEqualTo(1);
        assertThat(count("inventory_demo_sources", source)).isZero();
        assertThat(count("inventory_demo_objects", source)).isZero();
        JsonNode failed = inventory.jobs(source, "FAILED", 0, 20).items().getFirst();
        assertThat(failed.path("errorMessage").asText()).isEqualTo("Инвентаризация не выполнена");
        assertThat(failed.path("createdCount").asInt()).isZero();
        assertThat(failed.path("foundCount").asInt()).isZero();
        assertThat(events(source)).isZero();
        assertThat(audits(source, "INVENTORY_SUCCEEDED")).isZero();
        assertThat(audits(source, "INVENTORY_FAILED")).isEqualTo(1);
        assertThat(inventory.run(source, "collision", actor, null, "same-failure").path("id")).isEqualTo(failed.path("id"));
    }

    @Test void eventWriteFailureRollsBackSuccessfulAuditAndAllCatalogChanges() {
        UUID source = source("ACTIVE", "demo://default");
        String suffix = source.toString().replace("-", "");
        String function = "inventory_event_fail_" + suffix;
        jdbc.execute("create function " + function + "() returns trigger language plpgsql as $$ begin "
                + "if new.aggregate_id='" + source + "'::uuid then raise exception 'private internal marker'; end if; return new; end $$");
        jdbc.execute("create trigger " + function + " before insert on ecology_outbox_events for each row execute function " + function + "()");
        try {
            assertThatThrownBy(() -> inventory.run(source, "broken-outbox", actor, null, "atomic-test"))
                    .isInstanceOf(DataAccessException.class);
            assertThat(count("data_objects", source)).isZero();
            assertThat(count("inventory_demo_sources", source)).isZero();
            assertThat(events(source)).isZero();
            assertThat(audits(source, "INVENTORY_SUCCEEDED")).isZero();
            assertThat(audits(source, "INVENTORY_FAILED")).isEqualTo(1);
            JsonNode failed = inventory.jobs(source, "FAILED", 0, 20).items().getFirst();
            assertThat(failed.toString()).doesNotContain("private internal marker", "SQL", "exception");
        } finally {
            jdbc.execute("drop trigger " + function + " on ecology_outbox_events");
            jdbc.execute("drop function " + function + "()");
        }
    }

    @Test void successAuditFailureRollsBackCatalogAndKeepsIndependentFailedJournal() {
        UUID source = source("ACTIVE", "demo://default");
        String function = "inventory_audit_fail_" + source.toString().replace("-", "");
        jdbc.execute("create function " + function + "() returns trigger language plpgsql as $$ begin "
                + "if new.action='INVENTORY_SUCCEEDED' and new.after_state->>'sourceId'='" + source + "' then "
                + "raise exception 'audit unavailable'; end if; return new; end $$");
        jdbc.execute("create trigger " + function + " before insert on audit_events for each row execute function " + function + "()");
        try {
            assertThatThrownBy(() -> inventory.run(source, "broken-audit", actor, null, "audit-atomic-test"))
                    .isInstanceOf(DataAccessException.class);
            assertThat(count("data_objects", source)).isZero();
            assertThat(count("inventory_demo_objects", source)).isZero();
            assertThat(count("inventory_demo_sources", source)).isZero();
            assertThat(events(source)).isZero();
            assertThat(inventory.jobs(source, "FAILED", 0, 20).totalElements()).isEqualTo(1);
        } finally {
            jdbc.execute("drop trigger " + function + " on audit_events");
            jdbc.execute("drop function " + function + "()");
        }
    }

    @Test void concurrentSameKeyHasOneSeedOneJobOneAuditAndOneEvent() throws Exception {
        UUID source = source("ACTIVE", "demo://default");
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return inventory.run(source, "parallel", actor, null, "parallel-one"); });
            var second = pool.submit(() -> { start.await(); return inventory.run(source, "parallel", actor, null, "parallel-two"); });
            start.countDown();
            JsonNode a = first.get(30, TimeUnit.SECONDS), b = second.get(30, TimeUnit.SECONDS);
            assertThat(a.path("id")).isEqualTo(b.path("id"));
            assertThat(a.path("replayed").asBoolean()).isNotEqualTo(b.path("replayed").asBoolean());
        }
        assertThat(count("data_objects", source)).isEqualTo(4);
        assertThat(count("inventory_jobs", source)).isEqualTo(1);
        assertThat(count("inventory_demo_sources", source)).isEqualTo(1);
        assertThat(audits(source, "INVENTORY_SUCCEEDED")).isEqualTo(1);
        assertThat(events(source)).isEqualTo(1);
    }

    @Test void sourcePreconditionsKeysAndPagingAreValidatedWithoutStartingJobs() {
        UUID inactive = source("INACTIVE", "demo://default");
        UUID unsupported = source("ACTIVE", "https://example.invalid/arbitrary");
        assertThatThrownBy(() -> inventory.run(UUID.randomUUID(), null, actor, null, "missing")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> inventory.run(inactive, null, actor, null, "inactive")).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> inventory.run(unsupported, null, actor, null, "unsupported")).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> inventory.run(unsupported, " ", actor, null, "bad-key")).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> inventory.jobs(null, "RUNNING", 0, 20)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> inventory.jobs(null, null, -1, 20)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> inventory.jobs(null, null, 0, 101)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> inventory.job(UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class);
        assertThat(count("inventory_jobs", inactive)).isZero();
        assertThat(count("inventory_jobs", unsupported)).isZero();
    }

    @Test void oversizedScanIsRejectedWithoutPartialCatalogChanges() {
        UUID source = source("ACTIVE", "demo://default");
        inventory.run(source, null, actor, null, "initial");
        jdbc.update("insert into inventory_demo_objects(source_id,external_object_id,storage_state,payload,document,updated_at) "
                + "select ?, 'extra-'||n,'ACTIVE',decode('01','hex'),'{}'::jsonb,now() from generate_series(1,4997) n", source);
        assertThatThrownBy(() -> inventory.run(source, null, actor, null, "too-large"))
                .isInstanceOf(BusinessRuleViolationException.class);
        assertThat(count("data_objects", source)).isEqualTo(4);
        assertThat(inventory.jobs(source, "FAILED", 0, 20).totalElements()).isEqualTo(1);
        assertThat(events(source)).isEqualTo(1);
    }

    private UUID source(String status, String externalRef) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into data_sources(id,name,type,external_ref,status,created_at,updated_at) "
                + "values (?,'inventory source','OTHER',?,?,now(),now())", id, externalRef, status);
        return id;
    }
    private long count(String table, UUID source) {
        return jdbc.queryForObject("select count(*) from " + table + " where source_id=?", Long.class, source);
    }
    private long events(UUID source) {
        return jdbc.queryForObject("select count(*) from ecology_outbox_events where aggregate_id=?", Long.class, source);
    }
    private long audits(UUID source, String action) {
        return jdbc.queryForObject("select count(*) from audit_events where action=? and after_state->>'sourceId'=?",
                Long.class, action, source.toString());
    }
}
