package com.bank.dcp.monitoring.source.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.enums.MeasurementSourceStatus;
import com.bank.dcp.monitoring.common.enums.MeasurementSourceType;
import java.time.Instant;
import java.util.UUID;

@lombok.Builder
public record MeasurementSourceResponse(
        @Schema(description = "UUID записи")
        UUID id,
        @Schema(description = "UUID ЦОД")
        UUID dataCenterId,
        @Schema(description = "Название")
        String name,
        @Schema(description = "Тип источника измерений")
        MeasurementSourceType type,
        @Schema(description = "Адрес источника; для SIMULATOR необязателен")
        String endpoint,
        @Schema(description = "Статус записи")
        MeasurementSourceStatus status,
        @Schema(description = "Интервал опроса, секунды")
        Integer pollIntervalSec,
        @Schema(description = "Время последнего успешного сбора, ISO-8601 UTC")
        Instant lastSuccessAt,
        @Schema(description = "Время последней ошибки, ISO-8601 UTC")
        Instant lastErrorAt,
        @Schema(description = "Сообщение последней ошибки")
        String lastError
) {
}
