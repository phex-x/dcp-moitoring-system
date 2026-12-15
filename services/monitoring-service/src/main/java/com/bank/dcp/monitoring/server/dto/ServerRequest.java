package com.bank.dcp.monitoring.server.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import jakarta.validation.constraints.NotBlank;
import lombok.Builder;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.PastOrPresent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Builder
public record ServerRequest(
        @NotNull
        @Schema(description = "UUID стойки")
        UUID rackId,
        @NotBlank
        @Schema(description = "Имя хоста сервера")
        @Size(max = Constants.Validation.MAX_HOSTNAME_LENGTH) String hostname,
        @NotBlank
        @Schema(description = "Инвентарный номер")
        @Size(max = Constants.Validation.MAX_ASSET_TAG_LENGTH) String assetTag,
        @Schema(description = "Производитель")
        @Size(max = Constants.Validation.MAX_VENDOR_LENGTH) String vendor,
        @Schema(description = "Модель")
        @Size(max = Constants.Validation.MAX_VENDOR_LENGTH) String model,
        @Schema(description = "Число ядер CPU")
        @Positive Integer cpuCores,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Объём RAM, GB")
        BigDecimal ramGb,
        @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
        @Schema(description = "Номинальная мощность сервера, W")
        BigDecimal ratedPowerW,
        @Schema(description = "Статус записи")
        InfrastructureStatus status,
        @PastOrPresent
        @Schema(description = "Время установки, ISO-8601 UTC")
        Instant installedAt
) {
}
