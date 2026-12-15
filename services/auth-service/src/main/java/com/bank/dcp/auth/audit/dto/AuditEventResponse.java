package com.bank.dcp.auth.audit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Schema(description = "Событие аудита аутентификации.")
public record AuditEventResponse(
        @Schema(description = "UUID ресурса") UUID id,
        @Schema(description = "UUID пользователя, совершившего действие; null для анонимного события", nullable = true) UUID actorUserId,
        @Schema(description = "Логин пользователя; при входе также допускается email", example = "operator") String username,
        @Schema(description = "Тип события аудита", example = "USER_CREATE") String eventType,
                                @Schema(description = "Результат действия: SUCCESS или FAILURE", example = "SUCCESS") String outcome,
        @Schema(description = "IP клиента, если определён", example = "127.0.0.1") String ip,
        @Schema(description = "Время события, ISO-8601 UTC") Instant occurredAt,
                                @Schema(description = "Дополнительные данные события; могут отсутствовать") Map<String, Object> details) { }
