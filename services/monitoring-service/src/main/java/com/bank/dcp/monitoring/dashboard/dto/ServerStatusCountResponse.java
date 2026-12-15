package com.bank.dcp.monitoring.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import lombok.Builder;

@Builder
public record ServerStatusCountResponse(
        @Schema(description = "Статус записи")
        InfrastructureStatus status,
        @Schema(description = "Количество серверов")
        long count
) {
}
