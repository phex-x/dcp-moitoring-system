package com.bank.dcp.monitoring.source.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.MeasurementSourceStatus;
import com.bank.dcp.monitoring.common.enums.MeasurementSourceType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import java.util.UUID;

@Builder
public record MeasurementSourceRequest(
        @NotNull
        @Schema(description = "UUID ЦОД")
        UUID dataCenterId,
        @NotBlank
        @Size(max = Constants.Validation.MAX_NAME_LENGTH)
        @Schema(description = "Название")
        String name,
        @NotNull
        @Schema(description = "Тип источника измерений")
        MeasurementSourceType type,
        @Size(max = Constants.Validation.MAX_DESCRIPTION_LENGTH)
        @Schema(description = "Адрес источника; для SIMULATOR необязателен")
        String endpoint,
        @NotNull
        @Schema(description = "Статус записи")
        MeasurementSourceStatus status,
        @Min(Constants.Validation.MIN_POLL_INTERVAL_SECONDS)
        @Max(Constants.Validation.MAX_POLL_INTERVAL_SECONDS)
        @Schema(description = "Интервал опроса, секунды")
        Integer pollIntervalSec
) {
}
