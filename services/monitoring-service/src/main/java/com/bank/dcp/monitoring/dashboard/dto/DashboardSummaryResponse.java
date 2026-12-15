package com.bank.dcp.monitoring.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Builder
public record DashboardSummaryResponse(
        @Schema(description = "UUID ЦОД")
        UUID dataCenterId,
        @Schema(description = "Название ЦОД")
        String dataCenterName,
        @Schema(description = "Начало периода, ISO-8601 UTC")
        Instant from,
        @Schema(description = "Конец периода, ISO-8601 UTC; не раньше from")
        Instant to,
        @Schema(description = "Всего серверов")
        long serverCount,
        @Schema(description = "Количество активных серверов")
        long activeServerCount,
        @Schema(description = "Количество неактивных серверов")
        long inactiveServerCount,
        @Schema(description = "Количество серверов на обслуживании")
        long maintenanceServerCount,
        @Schema(description = "Количество списанных серверов")
        long decommissionedServerCount,
        @Schema(description = "Средняя мощность ЦОД за период, W")
        BigDecimal averagePowerW,
        @Schema(description = "Энергия за период, kWh")
        BigDecimal energyKwh,
        @Schema(description = "Целевое PUE, безразмерный коэффициент", example = "1.4")
        BigDecimal pueTarget,
        @Schema(description = "Отношение энергии всего ЦОД к энергии IT; null при отсутствии данных")
        BigDecimal pue,
        @Schema(description = "Доступен ли расчёт PUE")
        boolean pueAvailable
) {
}
