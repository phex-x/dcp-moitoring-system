package com.bank.dcp.monitoring.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Builder;

import java.util.List;
import java.util.UUID;

@Builder
public record DashboardServerStatusResponse(
        @Schema(description = "UUID ЦОД")
        UUID dataCenterId,
        @Schema(description = "Количество серверов для каждого статуса")
        List<ServerStatusCountResponse> statuses
) {
}
