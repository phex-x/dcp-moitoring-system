package com.bank.dcp.monitoring.dashboard.dto;

import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import lombok.Builder;

@Builder
public record ServerStatusCountResponse(
        InfrastructureStatus status,
        long count
) {
}
