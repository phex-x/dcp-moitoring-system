package com.bank.dcp.monitoring.server.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@lombok.Builder
public record ServerResponse(
        @Schema(description = "UUID записи")
        UUID id,
        @Schema(description = "UUID стойки")
        UUID rackId,
        @Schema(description = "Имя хоста сервера")
        String hostname,
        @Schema(description = "Инвентарный номер")
        String assetTag,
        @Schema(description = "Производитель")
        String vendor,
        @Schema(description = "Модель")
        String model,
        @Schema(description = "Число ядер CPU")
        Integer cpuCores,
        @Schema(description = "Объём RAM, GB")
        BigDecimal ramGb,
        @Schema(description = "Номинальная мощность сервера, W")
        BigDecimal ratedPowerW,
        @Schema(description = "Статус записи")
        InfrastructureStatus status,
        @Schema(description = "Время установки, ISO-8601 UTC")
        Instant installedAt,
        @Schema(description = "Время создания, ISO-8601 UTC")
        Instant createdAt,
        @Schema(description = "Время изменения, ISO-8601 UTC")
        Instant updatedAt
) {
}
