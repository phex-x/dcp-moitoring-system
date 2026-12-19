package com.bank.dcp.ecology.audit;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

class AuditServiceIntegrationTest extends AbstractEcologyIntegrationTest {
    @Autowired AuditService audit;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;

    @Test void auditRequiresCallerTransactionAndRollsBackWithBusinessWrite() {
        UUID actor = UUID.randomUUID(), resource = UUID.randomUUID();
        assertThatThrownBy(() -> audit.record(actor, "POLICY_CREATED", "RETENTION_POLICY", resource, null, null, null, "trace"))
                .isInstanceOf(IllegalTransactionStateException.class);
        var transaction = new TransactionTemplate(transactions);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            audit.record(actor, "POLICY_CREATED", "RETENTION_POLICY", resource, null, json.createObjectNode().put("name", "demo"), "127.0.0.1", "audit-rollback");
            throw new IllegalStateException("rollback fixture");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from audit_events where resource_id=?", Long.class, resource)).isZero();
    }

    @Test void historyFiltersPreserveJsonAndNormalizeUntrustedIpAndTrace() {
        UUID actor = UUID.randomUUID(), resource = UUID.randomUUID();
        var transaction = new TransactionTemplate(transactions);
        JsonNode before = json.createObjectNode().put("version", 1);
        JsonNode after = json.createObjectNode().put("version", 2);
        transaction.executeWithoutResult(status -> {
            audit.record(actor, "POLICY_UPDATED", "RETENTION_POLICY", resource, before, after, "not-an-address.example", "invalid trace\n");
            audit.record(actor, "POLICY_UPDATED", "RETENTION_POLICY", resource, before, after, "127.0.0.1", "audit-safe-2");
            audit.record(UUID.randomUUID(), "POLICY_CREATED", "RETENTION_POLICY", UUID.randomUUID(), null, after, null, "other");
        });
        var page = audit.history(actor, "POLICY_UPDATED", "RETENTION_POLICY", resource, Instant.now().minusSeconds(10), Instant.now().plusSeconds(10), 0, 1);
        assertThat(page.totalElements()).isEqualTo(2);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(page.items().getFirst().path("actorUserId").asText()).isEqualTo(actor.toString());
        var all = audit.history(actor, null, null, resource, null, null, 0, 20).items();
        assertThat(all).allSatisfy(row -> {
            assertThat(row.at("/beforeState/version").asInt()).isEqualTo(1);
            assertThat(row.at("/afterState/version").asInt()).isEqualTo(2);
            assertThat(row.path("traceId").asText()).matches("[A-Za-z0-9._:-]{1,128}");
        });
        assertThat(all).anySatisfy(row -> assertThat(row.path("ip").isNull()).isTrue());
        assertThat(all).anySatisfy(row -> assertThat(row.path("ip").asText()).isEqualTo("127.0.0.1"));
        assertThatThrownBy(() -> audit.history(null, null, null, null, Instant.now(), Instant.now().minusSeconds(5), 0, 20)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> audit.history(null, null, null, null, null, null, -1, 20)).isInstanceOf(InvalidRequestException.class);
    }
}
