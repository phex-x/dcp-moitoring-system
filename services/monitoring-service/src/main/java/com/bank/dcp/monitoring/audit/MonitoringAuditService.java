package com.bank.dcp.monitoring.audit;

import com.bank.dcp.monitoring.common.MonitoringProblems;
import com.bank.dcp.monitoring.common.exception.InvalidRequestException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
@RequiredArgsConstructor
public class MonitoringAuditService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void append(String action, String type, UUID id, Object before, Object after) {
        ObjectNode oldState = snapshot(before);
        ObjectNode newState = snapshot(after);
        if (same(oldState, newState)) return;
        redact(oldState);
        redact(newState);
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        UUID actor = authentication instanceof JwtAuthenticationToken jwt
                ? UUID.fromString(jwt.getToken().getSubject()) : new UUID(0, 0);
        var attributes = RequestContextHolder.getRequestAttributes();
        var request = attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
        String traceId = request == null ? UUID.randomUUID().toString() : MonitoringProblems.requestId(request);
        jdbc.update("""
                INSERT INTO audit_events(id, actor_user_id, action, resource_type, resource_id,
                    before_state, after_state, ip, trace_id, occurred_at)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), CAST(? AS inet), ?, ?)
                """, UUID.randomUUID(), actor, action, type, id,
                oldState == null ? null : oldState.toString(), newState == null ? null : newState.toString(),
                request == null ? null : request.getRemoteAddr(), traceId, Timestamp.from(Instant.now()));
    }

    private ObjectNode snapshot(Object value) {
        return value == null ? null : json.valueToTree(value);
    }

    private boolean same(ObjectNode before, ObjectNode after) {
        if (before == null || after == null) return before == after;
        var oldFields = before.deepCopy();
        var newFields = after.deepCopy();
        oldFields.remove("updatedAt");
        newFields.remove("updatedAt");
        return oldFields.equals(newFields);
    }

    private void redact(ObjectNode state) {
        if (state != null && state.hasNonNull("endpoint")) state.put("endpoint", "[redacted]");
    }

    @Transactional(readOnly = true)
    public AuditPage list(UUID actor, String action, String type, UUID resourceId,
                          Instant from, Instant to, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || from != null && to != null && from.isAfter(to)) {
            throw new InvalidRequestException("Некорректные параметры аудита");
        }
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> parameters = new ArrayList<>();
        filter(where, parameters, "actor_user_id = ?", actor);
        filter(where, parameters, "action = ?", auditFilter(action));
        filter(where, parameters, "resource_type = ?", auditFilter(type));
        filter(where, parameters, "resource_id = ?", resourceId);
        filter(where, parameters, "occurred_at >= ?", from == null ? null : Timestamp.from(from));
        filter(where, parameters, "occurred_at <= ?", to == null ? null : Timestamp.from(to));
        long count = jdbc.queryForObject("SELECT count(*) FROM audit_events" + where, Long.class, parameters.toArray());
        parameters.add(size);
        parameters.add((long) page * size);
        var events = jdbc.query("SELECT *, host(ip) AS ip_address FROM audit_events" + where
                + " ORDER BY occurred_at DESC, id ASC LIMIT ? OFFSET ?", (rs, row) ->
                new AuditEvent(rs.getObject("id", UUID.class), rs.getObject("actor_user_id", UUID.class),
                        rs.getString("action"), rs.getString("resource_type"), rs.getObject("resource_id", UUID.class),
                        parse(rs.getString("before_state")), parse(rs.getString("after_state")),
                        rs.getString("ip_address"), rs.getString("trace_id"), rs.getTimestamp("occurred_at").toInstant()),
                parameters.toArray());
        return new AuditPage(events, page, size, count, (count + size - 1) / size);
    }

    private String auditFilter(String value) {
        if (value == null) return null;
        if (value.isBlank() || value.strip().length() > 64) {
            throw new InvalidRequestException("Некорректные параметры аудита");
        }
        return value.strip();
    }

    private void filter(StringBuilder where, List<Object> args, String condition, Object value) {
        if (value != null) {
            where.append(" AND ").append(condition);
            args.add(value);
        }
    }

    private JsonNode parse(String value) {
        try {
            return value == null ? null : json.readTree(value);
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Invalid stored audit event", exception);
        }
    }

    public record AuditEvent(UUID id, UUID actorUserId, String action, String resourceType, UUID resourceId,
                             JsonNode beforeState, JsonNode afterState, String ip, String traceId, Instant occurredAt) {}
    public record AuditPage(List<AuditEvent> content, int page, int size, long totalElements, long totalPages) {}
}
