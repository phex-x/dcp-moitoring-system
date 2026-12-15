package com.bank.dcp.monitoring.measurement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@lombok.Builder
public record ServerMetricSnapshotResponse(
        @Schema(description = "UUID записи")
        UUID id,
        @Schema(description = "UUID сервера", example = "b080771a-3bd8-4fdc-90b0-d65dbb9722a8")
        UUID serverId,
        @Schema(description = "Время снимка метрик, ISO-8601 UTC")
        Instant capturedAt,
        @Schema(description = "Загрузка CPU, проценты")
        BigDecimal cpuLoadPct,
        @Schema(description = "Использование RAM, проценты")
        BigDecimal memoryUsagePct,
        @Schema(description = "Температура, °C")
        BigDecimal temperatureC,
        @Schema(description = "Входящий сетевой трафик, Mbps")
        BigDecimal networkInMbps,
        @Schema(description = "Исходящий сетевой трафик, Mbps")
        BigDecimal networkOutMbps
) {
}
