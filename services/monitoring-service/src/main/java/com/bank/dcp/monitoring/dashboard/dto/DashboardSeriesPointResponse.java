package com.bank.dcp.monitoring.dashboard.dto;

import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;

@Builder
public record DashboardSeriesPointResponse(
        Instant timestamp,
        BigDecimal powerW,
        BigDecimal energyKwh
) {
}
