package com.bank.dcp.monitoring.collector.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.bank.dcp.monitoring.common.enums.CollectorJobStatus;
import java.time.Instant;
import java.util.UUID;

@lombok.Builder
public record CollectorJobResponse(
        @Schema(description = "UUID записи")
        UUID id,
        @Schema(description = "UUID источника измерений")
        UUID sourceId,
        @Schema(description = "Время начала сбора, ISO-8601 UTC")
        Instant startedAt,
        @Schema(description = "Время завершения сбора, ISO-8601 UTC")
        Instant finishedAt,
        @Schema(description = "Число полученных записей")
        Long recordsReceived,
        @Schema(description = "Число сохранённых записей")
        Long recordsSaved,
        @Schema(description = "Число отклонённых записей")
        Long recordsRejected,
        @Schema(description = "Статус записи")
        CollectorJobStatus status,
        @Schema(description = "Описание ошибки сбора")
        String errorMessage
) {
}
