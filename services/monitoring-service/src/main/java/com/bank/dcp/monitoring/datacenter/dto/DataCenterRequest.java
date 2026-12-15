package com.bank.dcp.monitoring.datacenter.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import jakarta.validation.constraints.NotBlank;
import lombok.Builder;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.DecimalMax;
import java.math.BigDecimal;

@Builder
public record DataCenterRequest(
        @NotBlank
        @Schema(description = "Уникальный код")
        @Size(max = Constants.Validation.MAX_CODE_LENGTH) String code,
        @NotBlank
        @Schema(description = "Название")
        @Size(max = Constants.Validation.MAX_NAME_LENGTH) String name,
        @Schema(description = "Расположение ЦОД")
        @Size(max = Constants.Validation.MAX_LOCATION_LENGTH) String location,
        @Schema(description = "Идентификатор часового пояса, например Europe/Moscow")
        @Size(max = Constants.Validation.MAX_TIMEZONE_LENGTH) String timezone,
        @DecimalMin(Constants.Validation.MIN_PUE)
        @DecimalMax(Constants.Validation.MAX_PUE)
        @Schema(description = "Целевое PUE, безразмерный коэффициент", example = "1.4")
        BigDecimal pueTarget,
        @NotNull
        @Schema(description = "Статус записи")
        InfrastructureStatus status
) {
}
