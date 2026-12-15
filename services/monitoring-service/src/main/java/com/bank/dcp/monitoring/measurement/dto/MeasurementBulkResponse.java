package com.bank.dcp.monitoring.measurement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Builder;
import java.util.List;
import java.util.UUID;

@Builder
public record MeasurementBulkResponse(
        @Schema(description = "Число полученных измерений")
        int receivedCount,
        @Schema(description = "Число сохранённых измерений")
        int savedCount,
        @Schema(description = "UUID сохранённых измерений")
        List<UUID> measurementIds
) {}
