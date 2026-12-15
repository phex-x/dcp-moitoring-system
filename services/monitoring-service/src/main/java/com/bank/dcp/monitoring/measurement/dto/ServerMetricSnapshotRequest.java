package com.bank.dcp.monitoring.measurement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@lombok.Builder
public record ServerMetricSnapshotRequest(
        @NotNull
        @Schema(description = "UUID сервера", example = "b080771a-3bd8-4fdc-90b0-d65dbb9722a8")
        UUID serverId,
        @NotNull
        @PastOrPresent
        @Schema(description = "Время снимка метрик, ISO-8601 UTC")
        Instant capturedAt,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @DecimalMax(Constants.Validation.MAX_PERCENT)
        @Schema(description = "Загрузка CPU, проценты")
        BigDecimal cpuLoadPct,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @DecimalMax(Constants.Validation.MAX_PERCENT)
        @Schema(description = "Использование RAM, проценты")
        BigDecimal memoryUsagePct,
        @DecimalMin(Constants.Validation.MIN_TEMPERATURE)
        @DecimalMax(Constants.Validation.MAX_TEMPERATURE)
        @Schema(description = "Температура, °C")
        BigDecimal temperatureC,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Входящий сетевой трафик, Mbps")
        BigDecimal networkInMbps,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Исходящий сетевой трафик, Mbps")
        BigDecimal networkOutMbps
) {
}
