package com.bank.dcp.monitoring.measurement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.MeasurementQualityStatus;
import jakarta.validation.constraints.DecimalMin;
import org.springframework.format.annotation.DateTimeFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record MeasurementFilter(
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        @Schema(description = "Начало периода, ISO-8601 UTC")
        Instant from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        @Schema(description = "Конец периода, ISO-8601 UTC; не раньше from")
        Instant to,
        @Schema(description = "UUID ЦОД")
        UUID dataCenterId,
        @Schema(description = "UUID стойки")
        UUID rackId,
        @Schema(description = "UUID сервера", example = "b080771a-3bd8-4fdc-90b0-d65dbb9722a8")
        UUID serverId,
        @Schema(description = "UUID источника измерений")
        UUID sourceId,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Нижняя граница мощности, W")
        BigDecimal minPower,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Верхняя граница мощности, W; не меньше minPower")
        BigDecimal maxPower,
        @Schema(description = "Статус качества измерения")
        MeasurementQualityStatus qualityStatus
) {}
