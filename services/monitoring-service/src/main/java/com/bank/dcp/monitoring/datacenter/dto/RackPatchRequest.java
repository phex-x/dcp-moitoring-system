package com.bank.dcp.monitoring.datacenter.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import java.math.BigDecimal;
import java.util.UUID;

@Builder
public record RackPatchRequest(
        @Schema(description = "UUID ЦОД; null — оставить без изменений", nullable = true)
        UUID dataCenterId,
        @Size(max = Constants.Validation.MAX_CODE_LENGTH)
        @Schema(description = "Уникальный код; null — оставить без изменений", nullable = true)
        String code,
        @Size(max = Constants.Validation.MAX_NAME_LENGTH)
        @Schema(description = "Название; null — оставить без изменений", nullable = true)
        String name,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Допустимая мощность стойки, W; null — оставить без изменений", nullable = true)
        BigDecimal powerCapacityW,
        @Schema(description = "Статус записи; null — оставить без изменений", nullable = true)
        InfrastructureStatus status
) {}
