package com.bank.dcp.ecology.events;

import com.bank.dcp.ecology.common.exception.ResourceNotFoundException;
import com.bank.dcp.ecology.common.EcologyReadCache;
import java.time.Duration;
import org.springframework.transaction.annotation.Isolation;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Inbox и latest обновляются одной транзакцией; Kafka может повторить delivery после commit. */
@Service
public class MeasurementReadModelService {
    public static final String TOPIC="dcp.monitoring.measurement.v1";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final EcologyReadCache cache;
    public MeasurementReadModelService(JdbcTemplate jdbc,ObjectMapper json,EcologyReadCache cache){this.jdbc=jdbc;this.json=json;this.cache=cache;}

    @Transactional
    public void accept(String value) {
        JsonNode envelope=parse(value); JsonNode payload=envelope.path("payload");
        if(!envelope.isObject()||!TOPIC.equals(envelope.path("eventType").asText())
                ||!envelope.path("eventVersion").isIntegralNumber()||!envelope.path("eventVersion").canConvertToInt()
                ||envelope.path("eventVersion").intValue()!=1
                ||!"monitoring-service".equals(envelope.path("producer").asText())||!payload.isObject())throw invalid();
        UUID eventId=id(envelope,"eventId");time(envelope,"occurredAt");
        if(!envelope.path("correlationId").isTextual()||!envelope.path("correlationId").asText().matches("[A-Za-z0-9._:-]{1,128}"))throw invalid();
        if(!envelope.path("causationId").isNull()&&!envelope.path("causationId").isMissingNode())id(envelope,"causationId");
        UUID server=id(payload,"serverId"),measurement=id(payload,"measurementId"),source=id(payload,"sourceId");
        id(payload,"dataCenterId");id(payload,"rackId");Instant measured=time(payload,"measuredAt");
        if(!payload.path("powerW").isNumber()||payload.path("powerW").decimalValue().signum()<0)throw invalid();
        if(!payload.path("energyIntervalKwh").isNull()&&(!payload.path("energyIntervalKwh").isNumber()||payload.path("energyIntervalKwh").decimalValue().signum()<0))throw invalid();
        if(!Set.of("VALID","WARNING","INVALID").contains(payload.path("qualityStatus").asText()))throw invalid();
        Instant now=Instant.now();
        int inserted=jdbc.update("insert into event_inbox(event_id,event_type,received_at) values (?,?,?) on conflict do nothing",eventId,TOPIC,Timestamp.from(now));
        if(inserted==0)return;
        jdbc.update("""
                insert into monitoring_server_latest(server_id,measurement_id,source_id,measured_at,event_id,payload,updated_at)
                values (?,?,?,?,?,?::jsonb,?) on conflict(server_id) do update set
                measurement_id=excluded.measurement_id,source_id=excluded.source_id,measured_at=excluded.measured_at,
                event_id=excluded.event_id,payload=excluded.payload,updated_at=excluded.updated_at
                where (excluded.measured_at,excluded.event_id)>(monitoring_server_latest.measured_at,monitoring_server_latest.event_id)
                """,server,measurement,source,Timestamp.from(measured),eventId,payload.toString(),Timestamp.from(now));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public JsonNode latest(UUID serverId) {
        UUID version = jdbc.query("select event_id from monitoring_server_latest where server_id=?",
                (rs,row)->rs.getObject(1,UUID.class),serverId).stream().findFirst()
                .orElseThrow(()->new ResourceNotFoundException("Измерение сервера не найдено"));
        return cache.get("latest:" + serverId + ":" + version, Duration.ofSeconds(30), () ->
                jdbc.query("select payload::text from monitoring_server_latest where server_id=? and event_id=?",
                        (rs,row)->parse(rs.getString(1)),serverId,version)
                        .stream().findFirst().orElseThrow(()->new ResourceNotFoundException("Измерение сервера не найдено")));
    }
    private JsonNode parse(String value) {
        if(value==null||value.length()>65536)throw invalid();
        try{return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value);}
        catch(Exception ignored){throw invalid();}
    }
    private static UUID id(JsonNode node,String field) {
        String value=node.path(field).asText();
        try {UUID parsed=UUID.fromString(value);if(!parsed.toString().equalsIgnoreCase(value))throw invalid();return parsed;}
        catch(IllegalArgumentException ignored){throw invalid();}
    }
    private static Instant time(JsonNode node,String field){try{return Instant.parse(node.path(field).asText());}catch(RuntimeException ignored){throw invalid();}}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Некорректное событие измерения");}
}
