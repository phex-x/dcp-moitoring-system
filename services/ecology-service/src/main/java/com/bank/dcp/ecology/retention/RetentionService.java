package com.bank.dcp.ecology.retention;

import com.bank.dcp.ecology.audit.AuditService;
import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.common.exception.BusinessRuleViolationException;
import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import com.bank.dcp.ecology.common.exception.ResourceNotFoundException;
import com.bank.dcp.ecology.retention.RetentionModels.EvaluationRequest;
import com.bank.dcp.ecology.retention.RetentionModels.PolicyPatchRequest;
import com.bank.dcp.ecology.retention.RetentionModels.PolicyRequest;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Retention исполняется только над payload управляемого демонстрационного источника. */
@Service
@Transactional(readOnly = true)
public class RetentionService {
    private static final String POLICY_COLUMNS = "id,source_id,name,category,retention_days,archive_after_days,delete_after_days,approval_required,active,version,created_at,updated_at";
    private static final String ACTION_COLUMNS = "id,policy_id,object_id,source_id,action,status,policy_version,basis::text,created_at,approved_by,approved_at,executed_at,result";
    private static final Set<String> ACTION_STATUSES = Set.of("PENDING_APPROVAL", "APPROVED", "EXECUTED", "CANCELLED");
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AuditService audit;

    public RetentionService(JdbcTemplate jdbc, ObjectMapper json, AuditService audit) {
        this.jdbc = jdbc; this.json = json; this.audit = audit;
    }

    @Transactional
    public JsonNode createPolicy(PolicyRequest request, UUID actorUserId, String ip, String traceId) {
        actor(actorUserId);
        if (request == null || request.sourceId() == null) throw invalid();
        lockSource(request.sourceId(), true);
        Policy policy = new Policy(UUID.randomUUID(), request.sourceId(), required(request.name(), 120),
                optional(request.category(), 100), request.retentionDays(), request.archiveAfterDays(), request.deleteAfterDays(),
                request.approvalRequired() == null || request.approvalRequired(), request.active() == null || request.active(),
                1L, Instant.now(), Instant.now());
        validate(policy);
        jdbc.update("insert into retention_policies(" + POLICY_COLUMNS + ") values(?,?,?,?,?,?,?,?,?,?,?,?)",
                policy.id(), policy.sourceId(), policy.name(), policy.category(), policy.retentionDays(), policy.archiveDays(),
                policy.deleteDays(), policy.approvalRequired(), policy.active(), policy.version(), ts(policy.createdAt()), ts(policy.updatedAt()));
        JsonNode result = policyJson(policy(policy.id(), ""));
        audit.record(actorUserId, "POLICY_CREATED", "RETENTION_POLICY", policy.id(), null, result, ip, traceId);
        return result;
    }

    @Transactional
    public JsonNode patchPolicy(UUID id, PolicyPatchRequest request, UUID actorUserId, String ip, String traceId) {
        actor(actorUserId);
        if (id == null || request == null) throw invalid();
        // PATCH never acquires the source lock after the policy lock.
        Policy before = policy(id, " for update");
        Policy changed = new Policy(before.id(), before.sourceId(),
                request.name() == null ? before.name() : required(request.name(), 120),
                request.category() == null ? before.category() : optional(request.category(), 100),
                request.retentionDays() == null ? before.retentionDays() : request.retentionDays(),
                request.archiveAfterDays() == null ? before.archiveDays() : request.archiveAfterDays(),
                request.deleteAfterDays() == null ? before.deleteDays() : request.deleteAfterDays(),
                request.approvalRequired() == null ? before.approvalRequired() : request.approvalRequired(),
                request.active() == null ? before.active() : request.active(), before.version(), before.createdAt(), before.updatedAt());
        validate(changed);
        if (changed.equals(before)) return policyJson(before);
        if (before.version() == Long.MAX_VALUE) throw business("Версия политики исчерпана");
        changed = new Policy(changed.id(), changed.sourceId(), changed.name(), changed.category(), changed.retentionDays(),
                changed.archiveDays(), changed.deleteDays(), changed.approvalRequired(), changed.active(), before.version() + 1,
                before.createdAt(), Instant.now());
        jdbc.update("update retention_policies set name=?,category=?,retention_days=?,archive_after_days=?,delete_after_days=?,approval_required=?,active=?,version=?,updated_at=? where id=?",
                changed.name(), changed.category(), changed.retentionDays(), changed.archiveDays(), changed.deleteDays(),
                changed.approvalRequired(), changed.active(), changed.version(), ts(changed.updatedAt()), id);
        JsonNode result = policyJson(policy(id, ""));
        audit.record(actorUserId, "POLICY_UPDATED", "RETENTION_POLICY", id, policyJson(before), result, ip, traceId);
        return result;
    }

    public PageResponse<JsonNode> policies(UUID sourceId, int page, int size) {
        page(page, size);
        List<Object> args = new ArrayList<>();
        String where = " where true";
        if (sourceId != null) { where += " and source_id=?"; args.add(sourceId); }
        long total = jdbc.queryForObject("select count(*) from retention_policies" + where, Long.class, args.toArray());
        args.add(size); args.add((long) page * size);
        List<JsonNode> items = jdbc.query("select " + POLICY_COLUMNS + " from retention_policies" + where
                + " order by created_at desc,id asc limit ? offset ?", (rs, row) -> policyJson(mapPolicy(rs)), args.toArray());
        return response(items, page, size, total);
    }

    @Transactional
    public JsonNode evaluate(EvaluationRequest request, UUID actorUserId, String ip, String traceId) {
        actor(actorUserId);
        if (request == null || request.policyId() == null) throw invalid();
        UUID sourceId = policySource(request.policyId());
        lockSource(sourceId, true);
        Policy policy = policy(request.policyId(), " for share");
        requireActive(policy);
        Instant asOf = Instant.now();
        List<Candidate> candidates = candidates(sourceId, null);
        if (candidates.size() > 5000) throw business("Лимит оценки retention — 5000 объектов");
        Map<UUID, Candidate> byId = new HashMap<>();
        candidates.forEach(candidate -> byId.put(candidate.id(), candidate));
        List<Action> pending = jdbc.query("select " + ACTION_COLUMNS + " from retention_actions where policy_id=? and status in ('PENDING_APPROVAL','APPROVED') order by id for update",
                (rs, row) -> mapAction(rs), policy.id());
        Map<UUID, Action> reusable = new HashMap<>();
        long cancelled = 0;
        for (Action action : pending) {
            Candidate candidate = byId.get(action.objectId());
            String eligible = candidate == null ? null : eligibility(policy, candidate, asOf);
            if (action.action().equals(eligible) && sameBasis(action.basis(), basis(policy, candidate))) reusable.put(action.objectId(), action);
            else {
                jdbc.update("update retention_actions set status='CANCELLED',result=? where id=?", "Основание действия изменилось", action.id());
                cancelled++;
            }
        }
        long created = 0, reused = 0;
        for (Candidate candidate : candidates) {
            String eligible = eligibility(policy, candidate, asOf);
            if (eligible == null) continue;
            if (reusable.containsKey(candidate.id())) { reused++; continue; }
            jdbc.update("insert into retention_actions(id,policy_id,object_id,source_id,action,status,policy_version,basis,created_at) values(?,?,?,?,?,?,?,?::jsonb,?)",
                    UUID.randomUUID(), policy.id(), candidate.id(), sourceId, eligible,
                    policy.approvalRequired() ? "PENDING_APPROVAL" : "APPROVED", policy.version(), basis(policy, candidate).toString(), ts(asOf));
            created++;
        }
        ObjectNode result = json.createObjectNode();
        result.put("policyId", policy.id().toString()).put("asOf", asOf.toString()).put("scannedCount", candidates.size())
                .put("createdCount", created).put("reusedCount", reused).put("cancelledCount", cancelled);
        audit.record(actorUserId, "RETENTION_EVALUATED", "RETENTION_POLICY", policy.id(), null, result, ip, traceId);
        return result;
    }

    public PageResponse<JsonNode> actions(UUID sourceId, UUID policyId, String status, int page, int size) {
        page(page, size);
        if (status != null && !ACTION_STATUSES.contains(status)) throw invalid();
        StringBuilder where = new StringBuilder(" where true"); List<Object> args = new ArrayList<>();
        filter(where, args, "source_id", sourceId); filter(where, args, "policy_id", policyId); filter(where, args, "status", status);
        long total = jdbc.queryForObject("select count(*) from retention_actions" + where, Long.class, args.toArray());
        args.add(size); args.add((long) page * size);
        List<JsonNode> items = jdbc.query("select " + ACTION_COLUMNS + " from retention_actions" + where
                + " order by created_at desc,id asc limit ? offset ?", (rs, row) -> actionJson(mapAction(rs)), args.toArray());
        return response(items, page, size, total);
    }

    @Transactional
    public JsonNode approve(UUID id, UUID actorUserId, String ip, String traceId) {
        actor(actorUserId);
        Locked locked = lockAction(id);
        Action action = locked.action();
        if (action.status().equals("APPROVED") || action.status().equals("EXECUTED")) return actionJson(action);
        if (!action.status().equals("PENDING_APPROVAL")) throw business("Действие нельзя согласовать в текущем состоянии");
        revalidate(locked);
        JsonNode before = actionJson(action);
        jdbc.update("update retention_actions set status='APPROVED',approved_by=?,approved_at=? where id=?", actorUserId, ts(Instant.now()), id);
        JsonNode after = actionJson(action(id, ""));
        audit.record(actorUserId, "RETENTION_APPROVED", "RETENTION_ACTION", id, before, after, ip, traceId);
        return after;
    }

    @Transactional
    public JsonNode execute(UUID id, UUID actorUserId, String ip, String traceId) {
        actor(actorUserId);
        Locked locked = lockAction(id);
        Action action = locked.action();
        if (action.status().equals("EXECUTED")) return actionJson(action);
        if (!action.status().equals("APPROVED")) throw business("Для выполнения действия требуется согласование");
        Candidate candidate = revalidate(locked);
        ObjectNode before = executionState(action, candidate);
        Instant now = Instant.now();
        if (action.action().equals("ARCHIVE")) {
            int copied = jdbc.update("insert into inventory_demo_archives(source_id,external_object_id,payload,archived_at) select source_id,external_object_id,payload,? from inventory_demo_objects where source_id=? and external_object_id=? and storage_state='ACTIVE' and payload is not null",
                    ts(now), action.sourceId(), candidate.externalId());
            if (copied != 1) throw business("Содержимое объекта изменилось; повторите оценку");
            jdbc.update("update inventory_demo_objects set storage_state='ARCHIVED',payload=null,updated_at=? where source_id=? and external_object_id=?", ts(now), action.sourceId(), candidate.externalId());
            jdbc.update("update data_objects set status='ARCHIVED',updated_at=? where id=?", ts(now), candidate.id());
        } else {
            jdbc.update("delete from inventory_demo_archives where source_id=? and external_object_id=?", action.sourceId(), candidate.externalId());
            jdbc.update("update inventory_demo_objects set storage_state='DELETED',payload=null,updated_at=? where source_id=? and external_object_id=?", ts(now), action.sourceId(), candidate.externalId());
            jdbc.update("update data_objects set status='INACTIVE',updated_at=? where id=?", ts(now), candidate.id());
        }
        String result = action.action().equals("ARCHIVE") ? "Тестовый объект перенесён в архив" : "Тестовое содержимое удалено";
        jdbc.update("update retention_actions set status='EXECUTED',executed_at=?,result=? where id=?", ts(now), result, id);
        Action executed = action(id, "");
        Candidate afterCandidate = candidate(action.sourceId(), action.objectId());
        audit.record(actorUserId, "RETENTION_EXECUTED", "RETENTION_ACTION", id, before, executionState(executed, afterCandidate), ip, traceId);
        return actionJson(executed);
    }

    private Locked lockAction(UUID id) {
        if (id == null) throw invalid();
        List<UUID> sources = jdbc.query("select source_id from retention_actions where id=?", (rs, row) -> rs.getObject(1, UUID.class), id);
        if (sources.isEmpty()) throw missing("Действие retention не найдено");
        Source source = lockSource(sources.getFirst(), false);
        List<UUID> policies = jdbc.query("select policy_id from retention_actions where id=?", (rs, row) -> rs.getObject(1, UUID.class), id);
        if (policies.isEmpty()) throw missing("Действие retention не найдено");
        Policy policy = policy(policies.getFirst(), " for share");
        return new Locked(source, policy, action(id, " for update"));
    }

    private Candidate revalidate(Locked locked) {
        Source source = locked.source(); Policy policy = locked.policy(); Action action = locked.action();
        requireDemo(source); requireActive(policy);
        if (!source.active() || !policy.sourceId().equals(action.sourceId()) || action.policyVersion() != policy.version())
            throw business("Источник или политика изменились; повторите оценку retention");
        Candidate candidate = candidate(action.sourceId(), action.objectId());
        if (candidate == null || !sameBasis(action.basis(), basis(policy, candidate))
                || !action.action().equals(eligibility(policy, candidate, Instant.now())))
            throw business("Основание действия изменилось; повторите оценку retention");
        return candidate;
    }

    private Source lockSource(UUID id, boolean active) {
        List<Source> values = jdbc.query("select type,external_ref,status from data_sources where id=? for update",
                (rs, row) -> new Source(rs.getString(1), rs.getString(2), rs.getString(3).equals("ACTIVE")), id);
        if (values.isEmpty()) throw missing("Источник не найден");
        Source source = values.getFirst();
        if (active) { requireDemo(source); if (!source.active()) throw business("Требуется активный источник"); }
        return source;
    }
    private static void requireDemo(Source source) {
        if (!source.type().equals("OTHER") || !"demo://default".equals(source.externalRef()))
            throw business("Retention поддерживается только для управляемого DEMO-источника");
    }
    private UUID policySource(UUID id) {
        List<UUID> values = jdbc.query("select source_id from retention_policies where id=?", (rs, row) -> rs.getObject(1, UUID.class), id);
        if (values.isEmpty()) throw missing("Политика retention не найдена"); return values.getFirst();
    }
    private Policy policy(UUID id, String locking) {
        List<Policy> values = jdbc.query("select " + POLICY_COLUMNS + " from retention_policies where id=?" + locking, (rs, row) -> mapPolicy(rs), id);
        if (values.isEmpty()) throw missing("Политика retention не найдена"); return values.getFirst();
    }
    private Action action(UUID id, String locking) {
        List<Action> values = jdbc.query("select " + ACTION_COLUMNS + " from retention_actions where id=?" + locking, (rs, row) -> mapAction(rs), id);
        if (values.isEmpty()) throw missing("Действие retention не найдено"); return values.getFirst();
    }
    private List<Candidate> candidates(UUID sourceId, UUID id) {
        String sql = "select o.id,o.external_object_id,o.category,o.last_accessed_at,o.modified_at_source,o.created_at_source,o.retention_until,o.updated_at,o.checksum_sha256,o.size_bytes,o.status,d.storage_state from data_objects o join inventory_demo_objects d on d.catalog_object_id=o.id and d.source_id=o.source_id and d.external_object_id=o.external_object_id where o.source_id=?";
        if (id == null) return jdbc.query(sql + " and o.status in ('ACTIVE','ARCHIVED') order by o.id limit 5001", (rs, row) -> mapCandidate(rs), sourceId);
        return jdbc.query(sql + " and o.id=?", (rs, row) -> mapCandidate(rs), sourceId, id);
    }
    private Candidate candidate(UUID sourceId, UUID id) { return candidates(sourceId, id).stream().findFirst().orElse(null); }
    private String eligibility(Policy policy, Candidate candidate, Instant now) {
        if (!candidate.status().equals("ACTIVE") && !candidate.status().equals("ARCHIVED") || candidate.storageState().equals("DELETED")) return null;
        if (policy.category() != null && !policy.category().equalsIgnoreCase(candidate.category())) return null;
        Instant base = candidate.accessed() != null ? candidate.accessed() : candidate.modified() != null ? candidate.modified() : candidate.created();
        if (base == null) return null;
        long age = base.isAfter(now) ? 0 : Duration.between(base, now).toDays();
        if (policy.deleteDays() != null && age >= policy.deleteDays() && age >= policy.retentionDays()
                && (candidate.retentionUntil() == null || !candidate.retentionUntil().isAfter(now))) return "DELETE";
        if (policy.archiveDays() != null && age >= policy.archiveDays() && candidate.status().equals("ACTIVE") && candidate.storageState().equals("ACTIVE")) return "ARCHIVE";
        return null;
    }
    private ObjectNode basis(Policy policy, Candidate candidate) {
        ObjectNode result = json.createObjectNode();
        result.put("objectUpdatedAt", candidate.updated().toString()); result.put("checksumSha256", candidate.checksum());
        if (candidate.size() == null) result.putNull("sizeBytes"); else result.put("sizeBytes", candidate.size());
        result.put("status", candidate.status()).put("storageState", candidate.storageState()).put("policyVersion", policy.version());
        return result;
    }
    private static boolean sameBasis(JsonNode left, JsonNode right) {
        for (String field : List.of("objectUpdatedAt", "checksumSha256", "sizeBytes", "status", "storageState", "policyVersion"))
            if (!Objects.equals(left.path(field).asText(null), right.path(field).asText(null))) return false;
        return true;
    }
    private ObjectNode executionState(Action action, Candidate candidate) {
        ObjectNode state = json.createObjectNode(); state.set("action", actionJson(action));
        if (candidate == null) state.putNull("object"); else {
            ObjectNode object = state.putObject("object"); object.put("id", candidate.id().toString()).put("status", candidate.status()).put("storageState", candidate.storageState());
            if (candidate.size() == null) object.putNull("sizeBytes"); else object.put("sizeBytes", candidate.size());
        }
        return state;
    }
    private ObjectNode policyJson(Policy value) {
        ObjectNode result = json.createObjectNode(); result.put("id", value.id().toString()).put("sourceId", value.sourceId().toString())
                .put("name", value.name()).put("category", value.category()).put("retentionDays", value.retentionDays());
        nullable(result, "archiveAfterDays", value.archiveDays()); nullable(result, "deleteAfterDays", value.deleteDays());
        result.put("approvalRequired", value.approvalRequired()).put("active", value.active()).put("version", value.version())
                .put("createdAt", value.createdAt().toString()).put("updatedAt", value.updatedAt().toString()); return result;
    }
    private ObjectNode actionJson(Action value) {
        ObjectNode result = json.createObjectNode(); result.put("id", value.id().toString()).put("policyId", value.policyId().toString())
                .put("objectId", value.objectId().toString()).put("sourceId", value.sourceId().toString()).put("action", value.action())
                .put("status", value.status()).put("policyVersion", value.policyVersion()); result.set("basis", value.basis().deepCopy());
        result.put("createdAt", value.createdAt().toString()); result.put("approvedBy", value.approvedBy() == null ? null : value.approvedBy().toString());
        result.put("approvedAt", value.approvedAt() == null ? null : value.approvedAt().toString());
        result.put("executedAt", value.executedAt() == null ? null : value.executedAt().toString()); result.put("result", value.result()); return result;
    }
    private static Policy mapPolicy(ResultSet rs) throws SQLException {
        return new Policy(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getInt(5),
                rs.getObject(6, Integer.class), rs.getObject(7, Integer.class), rs.getBoolean(8), rs.getBoolean(9), rs.getLong(10), instant(rs, 11), instant(rs, 12));
    }
    private Action mapAction(ResultSet rs) throws SQLException {
        return new Action(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class),
                rs.getString(5), rs.getString(6), rs.getLong(7), read(rs.getString(8)), instant(rs, 9), rs.getObject(10, UUID.class),
                instant(rs, 11), instant(rs, 12), rs.getString(13));
    }
    private static Candidate mapCandidate(ResultSet rs) throws SQLException {
        return new Candidate(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), instant(rs, 4), instant(rs, 5), instant(rs, 6),
                instant(rs, 7), instant(rs, 8), rs.getString(9), rs.getObject(10, Long.class), rs.getString(11), rs.getString(12));
    }
    private static void validate(Policy policy) {
        if (policy.retentionDays() == null || policy.retentionDays() < 1 || policy.retentionDays() > 36500
                || policy.archiveDays() != null && policy.archiveDays() < 0 || policy.deleteDays() != null && policy.deleteDays() < 1
                || policy.archiveDays() == null && policy.deleteDays() == null
                || policy.deleteDays() != null && policy.deleteDays() < policy.retentionDays()
                || policy.deleteDays() != null && policy.archiveDays() != null && policy.deleteDays() < policy.archiveDays()) throw invalid();
    }
    private static void requireActive(Policy policy) { if (!policy.active()) throw business("Политика retention неактивна"); }
    private static String required(String value, int max) {
        if (value == null || value.strip().isEmpty() || value.strip().length() > max) throw invalid(); return value.strip();
    }
    private static String optional(String value, int max) { if (value == null || value.isBlank()) return null; return required(value, max); }
    private static void actor(UUID value) { if (value == null) throw invalid(); }
    private static void page(int page, int size) { if (page < 0 || size < 1 || size > 100) throw invalid(); }
    private static void nullable(ObjectNode node, String field, Integer value) { if (value == null) node.putNull(field); else node.put(field, value); }
    private static void filter(StringBuilder where, List<Object> args, String column, Object value) {
        if (value != null) { where.append(" and ").append(column).append("=?"); args.add(value); }
    }
    private JsonNode read(String value) {
        try { return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value); }
        catch (Exception exception) { throw new IllegalStateException("Некорректный сохранённый документ retention", exception); }
    }
    private static Instant instant(ResultSet rs, int column) throws SQLException { Timestamp value = rs.getTimestamp(column); return value == null ? null : value.toInstant(); }
    private static Timestamp ts(Instant instant) { return Timestamp.from(instant); }
    private static PageResponse<JsonNode> response(List<JsonNode> items, int page, int size, long total) { return new PageResponse<>(items, page, size, total, (int) ((total + size - 1) / size)); }
    private static InvalidRequestException invalid() { return new InvalidRequestException("Некорректные параметры политики или действия retention"); }
    private static BusinessRuleViolationException business(String message) { return new BusinessRuleViolationException(message); }
    private static ResourceNotFoundException missing(String message) { return new ResourceNotFoundException(message); }
    private record Source(String type, String externalRef, boolean active) {}
    private record Policy(UUID id, UUID sourceId, String name, String category, Integer retentionDays, Integer archiveDays,
            Integer deleteDays, boolean approvalRequired, boolean active, long version, Instant createdAt, Instant updatedAt) {}
    private record Action(UUID id, UUID policyId, UUID objectId, UUID sourceId, String action, String status, long policyVersion,
            JsonNode basis, Instant createdAt, UUID approvedBy, Instant approvedAt, Instant executedAt, String result) {}
    private record Candidate(UUID id, String externalId, String category, Instant accessed, Instant modified, Instant created,
            Instant retentionUntil, Instant updated, String checksum, Long size, String status, String storageState) {}
    private record Locked(Source source, Policy policy, Action action) {}
}
