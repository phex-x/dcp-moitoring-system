package com.bank.dcp.ecology.inventory;

import com.bank.dcp.ecology.audit.AuditService;
import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.common.exception.BusinessRuleViolationException;
import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import com.bank.dcp.ecology.common.exception.ResourceConflictException;
import com.bank.dcp.ecology.common.exception.ResourceNotFoundException;
import com.bank.dcp.ecology.events.EcologyEventOutbox;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Сканирует только принадлежащее приложению DEMO-хранилище, без внешнего файлового/сетевого IO. */
@Service
@Transactional(readOnly = true)
public class InventoryService {
    private static final Logger LOG = LoggerFactory.getLogger(InventoryService.class);
    private static final String EVENT = "dcp.ecology.inventory-completed.v1";
    private static final String JOB_SELECT = "select id,source_id,actor_user_id,started_at,finished_at,status,"
            + "found_count,created_count,updated_count,deleted_count,error_message from inventory_jobs";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AuditService audit;
    private final EcologyEventOutbox events;
    private final TransactionTemplate transaction;

    public InventoryService(JdbcTemplate jdbc, ObjectMapper json, AuditService audit,
            EcologyEventOutbox events, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.json = json;
        this.audit = audit;
        this.events = events;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public JsonNode run(UUID sourceId, String idempotencyKey, UUID actorUserId, String ip, String traceId) {
        if (sourceId == null || actorUserId == null) throw invalid();
        if (idempotencyKey != null && !idempotencyKey.matches("[A-Za-z0-9._:-]{1,128}")) throw invalid();
        Instant started = now();
        UUID jobId = UUID.randomUUID();
        AtomicBoolean accepted = new AtomicBoolean();
        try {
            return transaction.execute(status -> {
                requireSource(sourceId);
                if (idempotencyKey != null) {
                    var previous = jdbc.query(JOB_SELECT + " where source_id=? and request_key=?",
                            this::jobDocument, sourceId, idempotencyKey);
                    if (!previous.isEmpty()) return replay(previous.getFirst(), true);
                }
                accepted.set(true);
                seedOnce(sourceId, started);
                Counts counts = scan(sourceId, started);
                insertJob(jobId, sourceId, idempotencyKey, actorUserId, started, "SUCCEEDED", counts, null);
                JsonNode result = job(jobId);
                audit.record(actorUserId, "INVENTORY_SUCCEEDED", "INVENTORY_JOB", jobId,
                        null, result, ip, traceId);
                ObjectNode payload = json.createObjectNode();
                payload.put("jobId", jobId.toString()).put("sourceId", sourceId.toString())
                        .put("foundCount", counts.found()).put("createdCount", counts.created())
                        .put("updatedCount", counts.updated()).put("deletedCount", counts.deleted())
                        .put("completedAt", result.path("finishedAt").asText());
                events.enqueue(EVENT, sourceId, payload, traceId);
                return replay(result, false);
            });
        } catch (RuntimeException failure) {
            if (accepted.get()) recordFailure(jobId, sourceId, idempotencyKey, actorUserId, started, ip, traceId);
            throw failure;
        }
    }

    public PageResponse<JsonNode> jobs(UUID sourceId, String status, int page, int size) {
        page(page, size);
        if (status != null && !List.of("SUCCEEDED", "FAILED").contains(status)) throw invalid();
        String where = " where (?::uuid is null or source_id=?::uuid) and (?::varchar is null or status=?)";
        Object[] filters = {sourceId, sourceId, status, status};
        long total = jdbc.queryForObject("select count(*) from inventory_jobs" + where, Long.class, filters);
        List<Object> arguments = new ArrayList<>();
        java.util.Collections.addAll(arguments, filters);
        arguments.add(size);
        arguments.add((long) page * size);
        List<JsonNode> rows = jdbc.query(JOB_SELECT + where + " order by started_at desc,id asc limit ? offset ?",
                (rs, row) -> jobDocument(rs, row), arguments.toArray());
        return new PageResponse<>(rows, page, size, total, (int) ((total + size - 1) / size));
    }

    public JsonNode job(UUID id) {
        if (id == null) throw invalid();
        return jdbc.query(JOB_SELECT + " where id=?", this::jobDocument, id).stream()
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Задание инвентаризации не найдено"));
    }

    private void requireSource(UUID id) {
        var sources = jdbc.query("select type,external_ref,status from data_sources where id=? for update",
                (rs, row) -> new Source(rs.getString(1), rs.getString(2), rs.getString(3)), id);
        if (sources.isEmpty()) throw new ResourceNotFoundException("Источник не найден");
        Source source = sources.getFirst();
        if (!"ACTIVE".equals(source.status()))
            throw new BusinessRuleViolationException("Для инвентаризации требуется активный источник");
        if (!"OTHER".equals(source.type()) || !"demo://default".equals(source.externalRef()))
            throw new BusinessRuleViolationException("Источник не поддерживает демонстрационную инвентаризацию");
    }

    private void seedOnce(UUID sourceId, Instant seedTime) {
        if (jdbc.queryForObject("select exists(select 1 from inventory_demo_sources where source_id=?)",
                Boolean.class, sourceId)) return;
        jdbc.update("insert into inventory_demo_sources(source_id,seed_version,seeded_at) values (?,1,?)",
                sourceId, timestamp(seedTime));
        seed(sourceId, "demo-current", "Актуальный отчёт", "REPORT", "demo-owner", 1, 7,
                "current demo report\n", seedTime);
        seed(sourceId, "demo-copy-1", "Копия отчёта 1", "REPORT", "demo-owner", 120, 400,
                "duplicate demo report\n", seedTime);
        seed(sourceId, "demo-copy-2", "Копия отчёта 2", "REPORT", null, 120, 400,
                "duplicate demo report\n", seedTime);
        seed(sourceId, "demo-old", "Устаревший журнал", "LOG", null, 400, 800,
                "old demo log\n", seedTime);
    }

    private void seed(UUID sourceId, String externalId, String name, String category, String owner,
            int accessedDays, int createdDays, String content, Instant seedTime) {
        ObjectNode document = json.createObjectNode();
        document.put("name", name).put("dataType", "TEXT").put("category", category).put("ownerRef", owner)
                .put("recordCount", 1).put("createdAtSource", seedTime.minus(Duration.ofDays(createdDays)).toString())
                .put("modifiedAtSource", seedTime.minus(Duration.ofDays(accessedDays + 1L)).toString())
                .put("lastAccessedAt", seedTime.minus(Duration.ofDays(accessedDays)).toString());
        if (accessedDays > 90) document.put("retentionUntil", seedTime.minus(Duration.ofDays(30)).toString());
        else document.putNull("retentionUntil");
        jdbc.update("insert into inventory_demo_objects(source_id,external_object_id,storage_state,payload,document,updated_at) "
                        + "values (?,?,'ACTIVE',?,?::jsonb,?)", sourceId, externalId,
                content.getBytes(StandardCharsets.UTF_8), document.toString(), timestamp(seedTime));
    }

    private Counts scan(UUID sourceId, Instant changedAt) {
        List<DemoObject> objects = jdbc.query("select d.external_object_id,d.catalog_object_id,d.storage_state,"
                        + "case when d.storage_state='ARCHIVED' then a.payload else d.payload end,d.document::text "
                        + "from inventory_demo_objects d left join inventory_demo_archives a "
                        + "on a.source_id=d.source_id and a.external_object_id=d.external_object_id "
                        + "where d.source_id=? order by d.external_object_id limit 5001",
                (rs, row) -> new DemoObject(rs.getString(1), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getBytes(4), parse(rs.getString(5))), sourceId);
        if (objects.size() > 5000) throw new BusinessRuleViolationException("Лимит инвентаризации — 5000 объектов");
        long found = 0, created = 0, updated = 0, deleted = 0;
        for (DemoObject object : objects) {
            if ("DELETED".equals(object.storageState())) {
                if (object.catalogId() != null) {
                    deleted += jdbc.update("update data_objects set status='INACTIVE',updated_at=? "
                                    + "where id=? and source_id=? and external_object_id=? and status<>'INACTIVE'",
                            timestamp(changedAt), object.catalogId(), sourceId, object.externalId());
                }
                continue;
            }
            found++;
            if (object.payload() == null)
                throw new BusinessRuleViolationException("Содержимое демонстрационного объекта недоступно");
            CatalogValues desired = values(object);
            if (object.catalogId() == null) {
                if (jdbc.queryForObject("select exists(select 1 from data_objects where source_id=? and external_object_id=?)",
                        Boolean.class, sourceId, object.externalId()))
                    throw new ResourceConflictException("Внешний идентификатор занят объектом ручного каталога");
                UUID catalogId = UUID.randomUUID();
                List<Object> arguments = new ArrayList<>();
                arguments.add(catalogId); arguments.add(sourceId); arguments.add(object.externalId());
                arguments.addAll(parameters(desired));
                arguments.add(timestamp(changedAt)); arguments.add(timestamp(changedAt));
                jdbc.update("insert into data_objects(id,source_id,external_object_id,name,data_type,category,owner_ref,"
                                + "size_bytes,record_count,created_at_source,modified_at_source,last_accessed_at,retention_until,"
                                + "checksum_sha256,status,discovered_at,updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        arguments.toArray());
                jdbc.update("update inventory_demo_objects set catalog_object_id=? where source_id=? and external_object_id=?",
                        catalogId, sourceId, object.externalId());
                created++;
            } else {
                CatalogValues current = catalogValues(object.catalogId(), sourceId, object.externalId());
                if (!current.equals(desired)) {
                    List<Object> arguments = parameters(desired);
                    arguments.add(timestamp(changedAt)); arguments.add(object.catalogId());
                    jdbc.update("update data_objects set name=?,data_type=?,category=?,owner_ref=?,size_bytes=?,record_count=?,"
                                    + "created_at_source=?,modified_at_source=?,last_accessed_at=?,retention_until=?,checksum_sha256=?,"
                                    + "status=?,updated_at=? where id=?", arguments.toArray());
                    updated++;
                }
            }
        }
        return new Counts(found, created, updated, deleted);
    }

    private CatalogValues values(DemoObject object) {
        JsonNode d = object.document();
        return new CatalogValues(d.path("name").asText(), d.path("dataType").asText(), text(d, "category"),
                text(d, "ownerRef"), (long) object.payload().length, d.path("recordCount").isNumber()
                        ? d.path("recordCount").longValue() : null,
                instant(d, "createdAtSource"), instant(d, "modifiedAtSource"), instant(d, "lastAccessedAt"),
                instant(d, "retentionUntil"), checksum(object.payload()),
                "ARCHIVED".equals(object.storageState()) ? "ARCHIVED" : "ACTIVE");
    }

    private CatalogValues catalogValues(UUID catalogId, UUID sourceId, String externalId) {
        return jdbc.query("select name,data_type,category,owner_ref,size_bytes,record_count,created_at_source,"
                        + "modified_at_source,last_accessed_at,retention_until,checksum_sha256,status from data_objects "
                        + "where id=? and source_id=? and external_object_id=?",
                (rs, row) -> new CatalogValues(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, Long.class), rs.getObject(6, Long.class), instant(rs, 7), instant(rs, 8),
                        instant(rs, 9), instant(rs, 10), rs.getString(11), rs.getString(12)), catalogId, sourceId, externalId)
                .stream().findFirst().orElseThrow(() -> new BusinessRuleViolationException("Связь демонстрационного каталога нарушена"));
    }

    private static List<Object> parameters(CatalogValues v) {
        List<Object> result = new ArrayList<>();
        java.util.Collections.addAll(result, v.name(), v.dataType(), v.category(), v.owner(), v.size(), v.records(),
                timestamp(v.created()), timestamp(v.modified()), timestamp(v.accessed()), timestamp(v.retention()),
                v.checksum(), v.status());
        return result;
    }

    private void insertJob(UUID id, UUID sourceId, String key, UUID actor, Instant started,
            String status, Counts counts, String error) {
        jdbc.update("insert into inventory_jobs(id,source_id,request_key,actor_user_id,started_at,finished_at,status,"
                        + "found_count,created_count,updated_count,deleted_count,error_message) values (?,?,?,?,?,?,?,?,?,?,?,?)",
                id, sourceId, key, actor, timestamp(started), timestamp(now()), status, counts.found(), counts.created(),
                counts.updated(), counts.deleted(), error);
    }

    private void recordFailure(UUID jobId, UUID sourceId, String key, UUID actor, Instant started, String ip, String trace) {
        try {
            transaction.executeWithoutResult(status -> {
                // Предыдущая транзакция уже завершилась: она больше не держит source lock.
                jdbc.queryForObject("select id from data_sources where id=? for update", UUID.class, sourceId);
                if (key != null && jdbc.queryForObject("select exists(select 1 from inventory_jobs where source_id=? and request_key=?)",
                        Boolean.class, sourceId, key)) return;
                insertJob(jobId, sourceId, key, actor, started, "FAILED", new Counts(0, 0, 0, 0),
                        "Инвентаризация не выполнена");
                audit.record(actor, "INVENTORY_FAILED", "INVENTORY_JOB", jobId, null, job(jobId), ip, trace);
            });
        } catch (RuntimeException recordingFailure) {
            LOG.error("Не удалось записать неуспешную инвентаризацию job={} source={}", jobId, sourceId);
        }
    }

    private ObjectNode jobDocument(ResultSet rs, int row) throws SQLException {
        ObjectNode result = json.createObjectNode();
        result.put("id", rs.getObject("id", UUID.class).toString())
                .put("sourceId", rs.getObject("source_id", UUID.class).toString())
                .put("actorUserId", rs.getObject("actor_user_id", UUID.class).toString())
                .put("startedAt", rs.getTimestamp("started_at").toInstant().toString())
                .put("finishedAt", rs.getTimestamp("finished_at").toInstant().toString())
                .put("status", rs.getString("status"))
                .put("foundCount", rs.getLong("found_count")).put("createdCount", rs.getLong("created_count"))
                .put("updatedCount", rs.getLong("updated_count")).put("deletedCount", rs.getLong("deleted_count"))
                .put("errorMessage", rs.getString("error_message")).put("replayed", false);
        return result;
    }

    private JsonNode replay(JsonNode result, boolean replayed) {
        ObjectNode response = result.deepCopy();
        response.put("replayed", replayed);
        return response;
    }

    private JsonNode parse(String value) {
        try { return json.readTree(value); }
        catch (Exception exception) { throw new IllegalStateException("Некорректный документ демонстрационного источника", exception); }
    }

    private static String text(JsonNode d, String field) { return d.path(field).isNull() || d.path(field).isMissingNode() ? null : d.path(field).asText(); }
    private static Instant instant(JsonNode d, String field) { String value = text(d, field); return value == null ? null : Instant.parse(value); }
    private static Instant instant(ResultSet rs, int column) throws SQLException { Timestamp value = rs.getTimestamp(column); return value == null ? null : value.toInstant(); }
    private static Timestamp timestamp(Instant value) { return value == null ? null : Timestamp.from(value); }
    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
    private static String checksum(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 недоступен", exception); }
    }
    private static void page(int page, int size) { if (page < 0 || size < 1 || size > 100) throw invalid(); }
    private static InvalidRequestException invalid() { return new InvalidRequestException("Некорректные параметры инвентаризации"); }
    private record Source(String type, String externalRef, String status) {}
    private record DemoObject(String externalId, UUID catalogId, String storageState, byte[] payload, JsonNode document) {}
    private record Counts(long found, long created, long updated, long deleted) {}
    private record CatalogValues(String name, String dataType, String category, String owner, Long size, Long records,
            Instant created, Instant modified, Instant accessed, Instant retention, String checksum, String status) {}
}
