package com.bank.dcp.monitoring.source.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Builder;
import java.time.Instant;
import java.util.UUID;

@Builder
public record SourceAvailabilityResponse(
        @Schema(description = "UUID источника измерений")
        UUID sourceId,
        @Schema(description = "Доступен ли источник")
        boolean available,
        @Schema(description = "Результат проверки")
        String message,
        @Schema(description = "Время проверки, ISO-8601 UTC")
        Instant checkedAt
) {}
