package com.bank.dcp.monitoring.datacenter.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@lombok.Builder
public record DataCenterResponse(
        @Schema(description = "UUID записи")
        UUID id,
        @Schema(description = "Уникальный код")
        String code,
        @Schema(description = "Название")
        String name,
        @Schema(description = "Расположение ЦОД")
        String location,
        @Schema(description = "Идентификатор часового пояса, например Europe/Moscow")
        String timezone,
        @Schema(description = "Целевое PUE, безразмерный коэффициент", example = "1.4")
        BigDecimal pueTarget,
        @Schema(description = "Статус записи")
        InfrastructureStatus status,
        @Schema(description = "Время создания, ISO-8601 UTC")
        Instant createdAt,
        @Schema(description = "Время изменения, ISO-8601 UTC")
        Instant updatedAt
) {
}
