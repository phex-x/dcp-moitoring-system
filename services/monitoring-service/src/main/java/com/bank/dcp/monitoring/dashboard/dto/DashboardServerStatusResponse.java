package com.bank.dcp.monitoring.dashboard.dto;

import lombok.Builder;

import java.util.List;
import java.util.UUID;

@Builder
public record DashboardServerStatusResponse(
        UUID dataCenterId,
        List<ServerStatusCountResponse> statuses
) {
}
