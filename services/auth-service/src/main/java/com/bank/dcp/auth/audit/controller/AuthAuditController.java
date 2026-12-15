package com.bank.dcp.auth.audit.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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

@Tag(name = "Аудит аутентификации", description = "Чтение журнала; требуются AUDITOR или ADMIN")
@RestController
@RequestMapping("/api/v1/audit/auth")
public class AuthAuditController {
    private final AuthAuditService auditService;

    public AuthAuditController(AuthAuditService auditService) { this.auditService = auditService; }

    @Operation(summary = "События аудита", description = "Требуется AUDITOR или ADMIN. Границы периода: from включительно, to исключительно. Нумерация страниц с 0; размер 1–100.")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping
    public PageResponse<AuditEventResponse> list(
            @Parameter(description = "Точный тип события, например LOGIN или USER_CREATE") @RequestParam(required = false) String eventType,
            @Parameter(description = "UUID пользователя, совершившего действие") @RequestParam(required = false) UUID userId,
            @Parameter(description = "Начало периода включительно, ISO-8601 UTC") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @Parameter(description = "Конец периода исключительно, ISO-8601 UTC") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @Parameter(description = "Номер страницы с 0") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Размер страницы от 1 до 100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "Поле и направление: occurredAt,eventType,outcome; asc или desc") @RequestParam(defaultValue = "occurredAt,desc") String sort) {
        return auditService.list(eventType, userId, from, to, page, size, sort);
    }
}
