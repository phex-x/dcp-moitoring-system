package com.bank.dcp.auth.audit.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditEventResponse(
        UUID id,
        UUID actorUserId,
        String username,
        String eventType,
        String outcome,
        String ip,
        Instant occurredAt,
        Map<String, Object> details) { }
