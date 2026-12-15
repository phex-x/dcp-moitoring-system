package com.bank.dcp.auth.role.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

@Schema(description = "Полная замена набора ролей.")
public record ReplaceRolesRequest(@NotEmpty @Schema(description = "Коды ролей: ADMIN, STORAGE_ADMIN, AUDITOR, DATA_STEWARD, USER") List<@NotBlank String> roles) { }
