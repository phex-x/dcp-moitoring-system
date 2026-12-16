package com.bank.dcp.ecology.catalog.dto;

import com.bank.dcp.ecology.common.enums.DataObjectStatus;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record DataObjectResponse(UUID id, UUID sourceId, String externalObjectId, String name,
        String dataType, String category, String ownerRef, Long sizeBytes, Long recordCount,
        Instant createdAtSource, Instant modifiedAtSource, Instant lastAccessedAt, Instant retentionUntil,
        String checksumSha256, UUID parentObjectId, Integer versionNo, boolean isDerived,
        Map<String, Object> metadata, Instant discoveredAt, Instant updatedAt, DataObjectStatus status) {}
