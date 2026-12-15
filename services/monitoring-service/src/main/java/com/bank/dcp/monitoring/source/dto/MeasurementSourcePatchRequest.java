package com.bank.dcp.monitoring.source.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.MeasurementSourceStatus;
import com.bank.dcp.monitoring.common.enums.MeasurementSourceType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import java.util.UUID;

@Builder
public record MeasurementSourcePatchRequest(
        @Schema(description = "UUID ЦОД; null — оставить без изменений", nullable = true)
        UUID dataCenterId,
        @Size(max = Constants.Validation.MAX_NAME_LENGTH)
        @Schema(description = "Название; null — оставить без изменений", nullable = true)
        String name,
        @Schema(description = "Тип источника измерений; null — оставить без изменений", nullable = true)
        MeasurementSourceType type,
        @Size(max = Constants.Validation.MAX_DESCRIPTION_LENGTH)
        @Schema(description = "Адрес источника; для SIMULATOR необязателен; null — оставить без изменений", nullable = true)
        String endpoint,
        @Schema(description = "Статус записи; null — оставить без изменений", nullable = true)
        MeasurementSourceStatus status,
        @Min(Constants.Validation.MIN_POLL_INTERVAL_SECONDS)
        @Max(Constants.Validation.MAX_POLL_INTERVAL_SECONDS)
        @Schema(description = "Интервал опроса, секунды; null — оставить без изменений", nullable = true)
        Integer pollIntervalSec
) {}
