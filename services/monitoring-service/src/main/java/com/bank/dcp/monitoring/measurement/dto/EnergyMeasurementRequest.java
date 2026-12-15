package com.bank.dcp.monitoring.measurement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.MeasurementQualityStatus;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Builder
public record EnergyMeasurementRequest(
        @NotNull
        @Schema(description = "UUID сервера", example = "b080771a-3bd8-4fdc-90b0-d65dbb9722a8")
        UUID serverId,
        @NotNull
        @Schema(description = "UUID источника измерений")
        UUID sourceId,
        @NotNull
        @PastOrPresent
        @Schema(description = "Время измерения, ISO-8601 UTC", example = "2026-01-01T10:00:00Z")
        Instant measuredAt,
        @NotNull
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Мгновенная мощность, W", example = "250.5")
        BigDecimal powerW,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Энергия за интервал измерения, kWh")
        BigDecimal energyIntervalKwh,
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
        @NotNull
        @Schema(description = "Статус качества измерения")
        MeasurementQualityStatus qualityStatus,
        @Size(max = Constants.Validation.SHA_256_LENGTH)
        @Pattern(regexp = Constants.Validation.SHA_256_PATTERN)
        @Schema(description = "Контрольная сумма измерения")
        String checksum
) {}
