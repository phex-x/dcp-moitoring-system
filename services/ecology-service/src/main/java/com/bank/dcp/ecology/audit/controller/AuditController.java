package com.bank.dcp.ecology.audit.controller;

import com.bank.dcp.ecology.audit.AuditService;
import com.bank.dcp.ecology.common.PageResponse;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ecology/audit/events")
public class AuditController {
    private final AuditService service;
    public AuditController(AuditService service) { this.service = service; }
    @GetMapping
    public PageResponse<JsonNode> history(@RequestParam(required=false) UUID actorUserId,
            @RequestParam(required=false) String action, @RequestParam(required=false) String resourceType,
            @RequestParam(required=false) UUID resourceId,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return service.history(actorUserId, action, resourceType, resourceId, from, to, page, size);
    }
}
