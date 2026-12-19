package com.bank.dcp.ecology.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EcologyEventOutbox {
    public static final String INVENTORY_TOPIC="dcp.ecology.inventory-completed.v1";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public EcologyEventOutbox(JdbcTemplate jdbc,ObjectMapper json) {this.jdbc=jdbc;this.json=json;}

    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueue(String eventType,UUID aggregateId,JsonNode payload,String correlationId) {
        if(!INVENTORY_TOPIC.equals(eventType)||aggregateId==null||payload==null||!payload.isObject())
            throw new IllegalArgumentException("Некорректное доменное событие");
        UUID eventId=UUID.randomUUID();Instant now=Instant.now();
        String trace=correlationId!=null&&correlationId.matches("[A-Za-z0-9._:-]{1,128}")?correlationId:UUID.randomUUID().toString();
        var envelope=json.createObjectNode();
        envelope.put("eventId",eventId.toString()).put("eventType",eventType).put("eventVersion",1)
                .put("occurredAt",now.toString()).put("producer","ecology-service").put("correlationId",trace).putNull("causationId");
        envelope.set("payload",payload.deepCopy());
        jdbc.update("insert into ecology_outbox_events(id,aggregate_id,event_type,payload,created_at,status,attempts,next_attempt_at) values (?,?,?,?::jsonb,?,'PENDING',0,?)",
                eventId,aggregateId,eventType,envelope.toString(),Timestamp.from(now),Timestamp.from(now));
    }
}
