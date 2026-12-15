package com.bank.dcp.monitoring.measurement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.enums.MeasurementQualityStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@lombok.Builder
public record EnergyMeasurementResponse(
        @Schema(description = "UUID записи")
        UUID id,
        @Schema(description = "UUID сервера", example = "b080771a-3bd8-4fdc-90b0-d65dbb9722a8")
        UUID serverId,
        @Schema(description = "UUID источника измерений")
        UUID sourceId,
        @Schema(description = "Время измерения, ISO-8601 UTC", example = "2026-01-01T10:00:00Z")
        Instant measuredAt,
        @Schema(description = "Мгновенная мощность, W", example = "250.5")
        BigDecimal powerW,
        @Schema(description = "Энергия за интервал измерения, kWh")
        BigDecimal energyIntervalKwh,
        @Schema(description = "Загрузка CPU, проценты")
        BigDecimal cpuLoadPct,
        @Schema(description = "Использование RAM, проценты")
        BigDecimal memoryUsagePct,
        @Schema(description = "Температура, °C")
        BigDecimal temperatureC,
        @Schema(description = "Статус качества измерения")
        MeasurementQualityStatus qualityStatus,
        @Schema(description = "Контрольная сумма измерения")
        String checksum,
        @Schema(description = "Время создания, ISO-8601 UTC")
        Instant createdAt
) {
}
