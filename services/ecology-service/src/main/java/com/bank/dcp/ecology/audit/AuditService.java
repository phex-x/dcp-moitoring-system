package com.bank.dcp.ecology.audit;

import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.bank.dcp.ecology.common.EcologyCommandContext;
import java.net.InetAddress;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Append-only аудит, присоединённый к транзакции изменения предметных данных. */
@Service
public class AuditService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    @Value("${dcp.ecology.system-actor-id:00000000-0000-0000-0000-000000000001}")
    private UUID systemActor;

    public AuditService(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Записывает изменение от подтверждённого HTTP-актора либо фонового исполнителя. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordChange(String action, String resourceType, UUID resourceId, Object before, Object after) {
        JsonNode oldState = before == null ? null : json.valueToTree(before);
        JsonNode newState = after == null ? null : json.valueToTree(after);
        if (java.util.Objects.equals(oldState, newState)) return;
        var auth = SecurityContextHolder.getContext().getAuthentication();
        EcologyCommandContext context;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) throw invalid();
            context = EcologyCommandContext.from(jwt, attributes.getRequest());
        } else {
            context = new EcologyCommandContext(systemActor, null, MDC.get("traceId"));
        }
        record(context.actorUserId(), action, resourceType, resourceId, oldState, newState, context.ip(), context.traceId());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID actorUserId, String action, String resourceType, UUID resourceId,
            JsonNode beforeState, JsonNode afterState, String ip, String traceId) {
        if (actorUserId == null) throw invalid();
        String eventAction = text(action, 64);
        String type = text(resourceType, 64);
        if (beforeState != null && !beforeState.isObject() || afterState != null && !afterState.isObject())
            throw invalid();
        String trace = traceId != null && traceId.matches("[A-Za-z0-9._:-]{1,128}")
                ? traceId : UUID.randomUUID().toString();
        jdbc.update("insert into audit_events(id,actor_user_id,action,resource_type,resource_id,before_state,after_state,ip,trace_id,occurred_at) values(?,?,?,?,?,?::jsonb,?::jsonb,?::inet,?,?)",
                UUID.randomUUID(), actorUserId, eventAction, type, resourceId,
                beforeState == null ? null : beforeState.toString(),
                afterState == null ? null : afterState.toString(), literalIp(ip), trace, Timestamp.from(Instant.now()));
    }

    @Transactional(readOnly = true)
    public PageResponse<JsonNode> history(UUID actorUserId, String action, String resourceType,
            UUID resourceId, Instant from, Instant to, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || from != null && to != null && from.isAfter(to)) throw invalid();
        StringBuilder where = new StringBuilder(" where true");
        List<Object> args = new ArrayList<>();
        filter(where, args, "actor_user_id", actorUserId);
        filter(where, args, "action", action == null ? null : text(action, 64));
        filter(where, args, "resource_type", resourceType == null ? null : text(resourceType, 64));
        filter(where, args, "resource_id", resourceId);
        if (from != null) { where.append(" and occurred_at>=?"); args.add(Timestamp.from(from)); }
        if (to != null) { where.append(" and occurred_at<=?"); args.add(Timestamp.from(to)); }
        long total = jdbc.queryForObject("select count(*) from audit_events" + where, Long.class, args.toArray());
        args.add(size); args.add((long) page * size);
        List<JsonNode> values = jdbc.query("select id,actor_user_id,action,resource_type,resource_id,before_state::text,after_state::text,host(ip),trace_id,occurred_at from audit_events"
                + where + " order by occurred_at desc,id asc limit ? offset ?", (rs, row) -> {
                    ObjectNode event = json.createObjectNode();
                    event.put("id", rs.getObject(1, UUID.class).toString());
                    event.put("actorUserId", rs.getObject(2, UUID.class).toString());
                    event.put("action", rs.getString(3)); event.put("resourceType", rs.getString(4));
                    UUID id = rs.getObject(5, UUID.class);
                    if (id == null) event.putNull("resourceId"); else event.put("resourceId", id.toString());
                    event.set("beforeState", read(rs.getString(6))); event.set("afterState", read(rs.getString(7)));
                    event.put("ip", rs.getString(8)); event.put("traceId", rs.getString(9));
                    event.put("occurredAt", rs.getTimestamp(10).toInstant().toString());
                    return event;
                }, args.toArray());
        return new PageResponse<>(values, page, size, total, (int) ((total + size - 1) / size));
    }

    private static void filter(StringBuilder where, List<Object> args, String column, Object value) {
        if (value != null) { where.append(" and ").append(column).append("=?"); args.add(value); }
    }
    private JsonNode read(String value) {
        if (value == null) return json.nullNode();
        try { return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value); }
        catch (Exception exception) { throw new IllegalStateException("Некорректная запись аудита", exception); }
    }
    private static String text(String value, int max) {
        if (value == null || value.strip().isEmpty() || value.strip().length() > max) throw invalid();
        return value.strip();
    }
    private static String literalIp(String value) {
        if (value == null) return null;
        String ip = value.strip();
        boolean ipv4 = ip.matches("(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])(?:\\.(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])){3}");
        boolean ipv6 = ip.contains(":") && ip.matches("[0-9a-fA-F:]{2,45}");
        if (!ipv4 && !ipv6) return null;
        try { return InetAddress.getByName(ip).getHostAddress(); }
        catch (Exception exception) { return null; }
    }
    private static InvalidRequestException invalid() { return new InvalidRequestException("Некорректные параметры аудита"); }
}
