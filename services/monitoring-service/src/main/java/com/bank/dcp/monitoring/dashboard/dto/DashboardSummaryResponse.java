package com.bank.dcp.monitoring.dashboard.dto;

import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Builder
public record DashboardSummaryResponse(
        UUID dataCenterId,
        String dataCenterName,
        Instant from,
        Instant to,
        long serverCount,
        long activeServerCount,
        long inactiveServerCount,
        long maintenanceServerCount,
        long decommissionedServerCount,
        BigDecimal averagePowerW,
        BigDecimal energyKwh,
        BigDecimal pueTarget,
        BigDecimal pue,
        boolean pueAvailable
) {
}
