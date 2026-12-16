package com.bank.dcp.ecology.source.dto;

import com.bank.dcp.ecology.common.enums.DataSourceStatus;
import com.bank.dcp.ecology.common.enums.DataSourceType;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record DataSourcePatchRequest(
        @Size(max = 150) String name,
        DataSourceType type,
        @Size(max = 255) String externalRef,
        UUID ownerUserId,
        @Size(max = 150) String department,
        DataSourceStatus status) {}
