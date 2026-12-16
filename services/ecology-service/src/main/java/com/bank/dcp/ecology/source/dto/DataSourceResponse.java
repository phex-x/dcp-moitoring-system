package com.bank.dcp.ecology.source.dto;

import com.bank.dcp.ecology.common.enums.DataSourceStatus;
import com.bank.dcp.ecology.common.enums.DataSourceType;
import java.time.Instant;
import java.util.UUID;

public record DataSourceResponse(UUID id, String name, DataSourceType type, String externalRef,
        UUID ownerUserId, String department, DataSourceStatus status, Instant createdAt, Instant updatedAt) {}
