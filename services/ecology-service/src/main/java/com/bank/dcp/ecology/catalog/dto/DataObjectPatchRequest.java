package com.bank.dcp.ecology.catalog.dto;

import com.bank.dcp.ecology.common.enums.DataObjectStatus;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;

public record DataObjectPatchRequest(
        @Size(max = 255) String name,
        @Size(max = 64) String dataType,
        @Size(max = 100) String category,
        @Size(max = 255) String ownerRef,
        @PositiveOrZero Long sizeBytes,
        @PositiveOrZero Long recordCount,
        Instant createdAtSource,
        Instant modifiedAtSource,
        Instant lastAccessedAt,
        Instant retentionUntil,
        @Size(max = 64) String checksumSha256,
        @Positive Integer versionNo,
        Boolean isDerived,
        Map<String, Object> metadata,
        DataObjectStatus status) {}
