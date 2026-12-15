package com.bank.dcp.monitoring.collector.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.CollectorJobStatus;
import com.bank.dcp.monitoring.common.validation.ValidCollectorJobTimeRange;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import java.time.Instant;
import java.util.UUID;

@lombok.Builder
@ValidCollectorJobTimeRange
public record CollectorJobRequest(
        @NotNull
        @Schema(description = "UUID источника измерений")
        UUID sourceId,
        @NotNull
        @PastOrPresent
        @Schema(description = "Время начала сбора, ISO-8601 UTC")
        Instant startedAt,
        @PastOrPresent
        @Schema(description = "Время завершения сбора, ISO-8601 UTC")
        Instant finishedAt,
        @Min(Constants.Validation.MIN_NON_NEGATIVE_COUNT)
        @Schema(description = "Число полученных записей")
        Long recordsReceived,
        @Min(Constants.Validation.MIN_NON_NEGATIVE_COUNT)
        @Schema(description = "Число сохранённых записей")
        Long recordsSaved,
        @Min(Constants.Validation.MIN_NON_NEGATIVE_COUNT)
        @Schema(description = "Число отклонённых записей")
        Long recordsRejected,
        @NotNull
        @Schema(description = "Статус записи")
        CollectorJobStatus status,
        @Schema(description = "Описание ошибки сбора")
        String errorMessage
) {
}
