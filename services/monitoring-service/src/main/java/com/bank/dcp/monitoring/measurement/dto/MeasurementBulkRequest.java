package com.bank.dcp.monitoring.measurement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import java.util.List;

@Builder
public record MeasurementBulkRequest(
        @NotEmpty
        @Size(max = Constants.Pagination.MAX_BULK_SIZE)
        @Schema(description = "Измерения для атомарного импорта; от 1 до 1000 элементов")
        List<@Valid EnergyMeasurementRequest> measurements
) {}
