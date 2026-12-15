package com.bank.dcp.monitoring.server.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Builder
public record ServerPatchRequest(
        @Schema(description = "UUID стойки; null — оставить без изменений", nullable = true)
        UUID rackId,
        @Size(max = Constants.Validation.MAX_HOSTNAME_LENGTH)
        @Schema(description = "Имя хоста сервера; null — оставить без изменений", nullable = true)
        String hostname,
        @Size(max = Constants.Validation.MAX_ASSET_TAG_LENGTH)
        @Schema(description = "Инвентарный номер; null — оставить без изменений", nullable = true)
        String assetTag,
        @Size(max = Constants.Validation.MAX_VENDOR_LENGTH)
        @Schema(description = "Производитель; null — оставить без изменений", nullable = true)
        String vendor,
        @Size(max = Constants.Validation.MAX_VENDOR_LENGTH)
        @Schema(description = "Модель; null — оставить без изменений", nullable = true)
        String model,
        @Positive
        @Schema(description = "Число ядер CPU; null — оставить без изменений", nullable = true)
        Integer cpuCores,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Объём RAM, GB; null — оставить без изменений", nullable = true)
        BigDecimal ramGb,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Номинальная мощность сервера, W; null — оставить без изменений", nullable = true)
        BigDecimal ratedPowerW,
        @Schema(description = "Статус записи; null — оставить без изменений", nullable = true)
        InfrastructureStatus status,
        @PastOrPresent
        @Schema(description = "Время установки, ISO-8601 UTC; null — оставить без изменений", nullable = true)
        Instant installedAt
) {}
