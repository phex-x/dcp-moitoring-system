package com.bank.dcp.monitoring.kafka;

import com.bank.dcp.monitoring.measurement.entity.EnergyMeasurement;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Событие фиксируется в той же локальной транзакции, что и измерение. */
@Service
public class MeasurementEventOutbox {
    public static final String TOPIC = "dcp.monitoring.measurement.v1";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public MeasurementEventOutbox(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc=jdbc; this.json=json; }

    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueue(EnergyMeasurement measurement) {
        UUID eventId=UUID.randomUUID(); Instant now=Instant.now();
        var payload=json.createObjectNode();
        payload.put("measurementId",measurement.getId().toString());
        payload.put("serverId",measurement.getServer().getId().toString());
        payload.put("sourceId",measurement.getSource().getId().toString());
        payload.put("rackId",measurement.getServer().getRack().getId().toString());
        payload.put("dataCenterId",measurement.getServer().getRack().getDataCenter().getId().toString());
        payload.put("measuredAt",measurement.getMeasuredAt().toString());
        payload.put("powerW",measurement.getPowerW());
        payload.put("energyIntervalKwh",measurement.getEnergyIntervalKwh());
        payload.put("qualityStatus",measurement.getQualityStatus().name());
        var envelope=json.createObjectNode();
        envelope.put("eventId",eventId.toString()).put("eventType",TOPIC).put("eventVersion",1)
                .put("occurredAt",now.toString()).put("producer","monitoring-service")
                .put("correlationId",correlationId()).putNull("causationId");
        envelope.set("payload",payload);
        jdbc.update("insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload,created_at,status,attempts,next_attempt_at) values (?,'SERVER',?,?,?::jsonb,?,'PENDING',0,?)",
                eventId,measurement.getServer().getId(),TOPIC,envelope.toString(),Timestamp.from(now),Timestamp.from(now));
    }

    private static String correlationId() {
        if(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            var request=attributes.getRequest(); Object attribute=request.getAttribute("dcp.requestId");
            String value=attribute instanceof String id?id:request.getHeader("X-Request-Id");
            if(value!=null&&value.matches("[A-Za-z0-9._:-]{1,128}"))return value;
        }
        return UUID.randomUUID().toString();
    }
}
