package com.bank.dcp.ecology.source.dto;

import com.bank.dcp.ecology.common.enums.DataSourceType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record DataSourceCreateRequest(
        @NotBlank @Size(max = 150) String name,
        @NotNull DataSourceType type,
        @Size(max = 255) String externalRef,
        UUID ownerUserId,
        @Size(max = 150) String department) {}
