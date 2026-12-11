package com.bank.dcp.auth.audit.controller;

import com.bank.dcp.auth.audit.dto.AuditEventResponse;
import com.bank.dcp.auth.audit.service.AuthAuditService;
import com.bank.dcp.auth.common.PageResponse;
import java.time.Instant;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/audit/auth")
public class AuthAuditController {
    private final AuthAuditService auditService;

    public AuthAuditController(AuthAuditService auditService) { this.auditService = auditService; }

    @GetMapping
    public PageResponse<AuditEventResponse> list(
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "occurredAt,desc") String sort) {
        return auditService.list(eventType, userId, from, to, page, size, sort);
    }
}
