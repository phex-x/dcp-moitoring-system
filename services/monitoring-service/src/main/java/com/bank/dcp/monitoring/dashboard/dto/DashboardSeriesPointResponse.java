package com.bank.dcp.monitoring.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;

@Builder
public record DashboardSeriesPointResponse(
        @Schema(description = "Начало интервала агрегации, ISO-8601 UTC")
        Instant timestamp,
        @Schema(description = "Мгновенная мощность, W", example = "250.5")
        BigDecimal powerW,
        @Schema(description = "Энергия за период, kWh")
        BigDecimal energyKwh
) {
}
