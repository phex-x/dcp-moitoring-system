package com.bank.dcp.ecology.catalog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record DataObjectCreateRequest(
        @NotNull UUID sourceId,
        @NotBlank @Size(max = 255) String externalObjectId,
        @NotBlank @Size(max = 255) String name,
        @NotBlank @Size(max = 64) String dataType,
        @Size(max = 100) String category,
        @Size(max = 255) String ownerRef,
        @PositiveOrZero Long sizeBytes,
        @PositiveOrZero Long recordCount,
        Instant createdAtSource,
        Instant modifiedAtSource,
        Instant lastAccessedAt,
        Instant retentionUntil,
        @Size(max = 64) String checksumSha256,
        UUID parentObjectId,
        @Positive Integer versionNo,
        Boolean isDerived,
        Map<String, Object> metadata) {}
