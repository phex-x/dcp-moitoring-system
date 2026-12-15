package com.bank.dcp.monitoring.datacenter.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import jakarta.validation.constraints.NotBlank;
import lombok.Builder;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMin;
import java.math.BigDecimal;
import java.util.UUID;

@Builder
public record RackRequest(
        @NotNull
        @Schema(description = "UUID ЦОД")
        UUID dataCenterId,
        @NotBlank
        @Schema(description = "Уникальный код")
        @Size(max = Constants.Validation.MAX_CODE_LENGTH) String code,
        @NotBlank
        @Schema(description = "Название")
        @Size(max = Constants.Validation.MAX_NAME_LENGTH) String name,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Допустимая мощность стойки, W")
        BigDecimal powerCapacityW,
        @Schema(description = "Статус записи")
        InfrastructureStatus status
) {
}
