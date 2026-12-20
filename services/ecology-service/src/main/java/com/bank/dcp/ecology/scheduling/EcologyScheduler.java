package com.bank.dcp.ecology.scheduling;

import com.bank.dcp.ecology.inventory.InventoryService;
import com.bank.dcp.ecology.retention.RetentionModels.EvaluationRequest;
import com.bank.dcp.ecology.retention.RetentionService;
import com.bank.dcp.ecology.scoring.ScoringModels.RecalculateRequest;
import com.bank.dcp.ecology.scoring.ScoringService;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "dcp.ecology.scheduling.enabled", havingValue = "true")
public class EcologyScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(EcologyScheduler.class);
    private static final long LOCK_ID = 0x44435045434F4C4FL;
    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final InventoryService inventory;
    private final ScoringService scoring;
    private final RetentionService retention;
    private final TransactionTemplate transaction;
    private final UUID actor;
    private final long interval;
    private final long budget;

    public EcologyScheduler(DataSource dataSource, JdbcTemplate jdbc, InventoryService inventory,
            ScoringService scoring, RetentionService retention, PlatformTransactionManager manager,
            @Value("${dcp.ecology.system-actor-id}") UUID actor,
            @Value("${dcp.ecology.scheduling.fixed-delay-ms}") long interval,
            @Value("${dcp.ecology.scheduling.volume-budget-bytes}") long budget) {
        if (interval < 1000 || budget <= 0) throw new IllegalArgumentException("Invalid ecology scheduler configuration");
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.scoring = scoring;
        this.retention = retention;
        this.actor = actor;
        this.interval = interval;
        this.budget = budget;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Scheduled(fixedDelayString = "${dcp.ecology.scheduling.fixed-delay-ms}")
    public void tick() {
        try (Connection connection = dataSource.getConnection()) {
            if (!lock(connection, "pg_try_advisory_lock")) return;
            try {
                runCycle();
            } finally {
                lock(connection, "pg_advisory_unlock");
            }
        } catch (SQLException | RuntimeException ex) {
            LOG.warn("Ошибка планировщика Ecology");
        }
    }

    private boolean lock(Connection connection, String function) throws SQLException {
        try (var statement = connection.prepareStatement("select " + function + "(?)")) {
            statement.setLong(1, LOCK_ID);
            try (var result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private void runCycle() {
        Instant now = Instant.now();
        long cycle = now.toEpochMilli() / interval;
        var sources = jdbc.query("select id from data_sources where status='ACTIVE' and type='OTHER' and external_ref='demo://default' order by id",
                (rs,row) -> rs.getObject(1, UUID.class));
        for (UUID source : sources) {
            try {
                if (!runTask(cycle, source, source, "INVENTORY", false,
                        () -> {
                            var result = inventory.run(source, "scheduler-" + cycle, actor, null, MDC.get("traceId"));
                            if (!"SUCCEEDED".equals(result.path("status").asText()))
                                throw new IllegalStateException("Inventory unsuccessful");
                        })) continue;
                runTask(cycle, source, source, "RECALCULATE", true,
                        () -> scoring.recalculate(new RecalculateRequest(source, null, null,
                                now.minus(Duration.ofHours(24)), now, budget, null, null, null)));
                var policies = jdbc.query("select id from retention_policies where source_id=? and active order by id",
                        (rs,row) -> rs.getObject(1, UUID.class), source);
                for (UUID policy : policies) {
                    if (!runTask(cycle, source, policy, "RETENTION_EVALUATE", true,
                            () -> retention.evaluate(new EvaluationRequest(policy), actor, null, MDC.get("traceId")))) continue;
                    var approved = jdbc.query("select id from retention_actions where policy_id=? and status='APPROVED' order by id",
                            (rs,row) -> rs.getObject(1, UUID.class), policy);
                    for (UUID action : approved) {
                        runTask(cycle, source, action, "RETENTION_EXECUTE", true,
                                () -> retention.execute(action, actor, null, MDC.get("traceId")));
                    }
                }
            } catch (RuntimeException ex) {
                LOG.warn("Ошибка цикла Ecology для источника {}", source);
            }
        }
    }

    private boolean runTask(long cycle, UUID source, UUID resource, String task, boolean atomic, Runnable work) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from ecology_scheduler_runs where cycle=? and task=? and resource_id=? and status='SUCCEEDED')
                """, Boolean.class, cycle, task, resource))) return true;
        Instant started = Instant.now();
        UUID job = UUID.randomUUID();
        MDC.put("traceId", job.toString());
        try {
            Runnable success = () -> journal(job, cycle, source, resource, task, started, "SUCCEEDED", null);
            if (atomic) {
                transaction.executeWithoutResult(status -> { work.run(); success.run(); });
            } else {
                work.run();
                success.run();
            }
            return true;
        } catch (RuntimeException ex) {
            journal(job, cycle, source, resource, task, started, "FAILED", "Операция Ecology не выполнена");
            LOG.warn("Ошибка фоновой операции {}", task);
            return false;
        } finally {
            MDC.remove("traceId");
        }
    }

    private void journal(UUID job, long cycle, UUID source, UUID resource, String task, Instant started,
            String status, String error) {
        jdbc.update("""
                insert into ecology_scheduler_runs(id,cycle,source_id,resource_id,task,started_at,finished_at,status,error)
                values(?,?,?,?,?,?,?,?,?) on conflict(cycle,task,resource_id) do update set
                id=excluded.id,started_at=excluded.started_at,finished_at=excluded.finished_at,status=excluded.status,error=excluded.error
                """,job,cycle,source,resource,task,Timestamp.from(started),Timestamp.from(Instant.now()),status,error);
    }
}
