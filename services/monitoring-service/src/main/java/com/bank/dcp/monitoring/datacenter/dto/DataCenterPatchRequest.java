package com.bank.dcp.monitoring.datacenter.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import java.math.BigDecimal;

@Builder
public record DataCenterPatchRequest(
        @Size(max = Constants.Validation.MAX_CODE_LENGTH)
        @Schema(description = "Уникальный код; null — оставить без изменений", nullable = true)
        String code,
        @Size(max = Constants.Validation.MAX_NAME_LENGTH)
        @Schema(description = "Название; null — оставить без изменений", nullable = true)
        String name,
        @Size(max = Constants.Validation.MAX_LOCATION_LENGTH)
        @Schema(description = "Расположение ЦОД; null — оставить без изменений", nullable = true)
        String location,
        @Size(max = Constants.Validation.MAX_TIMEZONE_LENGTH)
        @Schema(description = "Идентификатор часового пояса, например Europe/Moscow; null — оставить без изменений", nullable = true)
        String timezone,
        @DecimalMin(Constants.Validation.MIN_PUE)
        @DecimalMax(Constants.Validation.MAX_PUE)
        @Schema(description = "Целевое PUE, безразмерный коэффициент; null — оставить без изменений", nullable = true)
        BigDecimal pueTarget,
        @Schema(description = "Статус записи; null — оставить без изменений", nullable = true)
        InfrastructureStatus status
) {}
